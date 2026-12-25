//! Дорога xTunnel мимо VPN.
//!
//! VPN на компьютере может обрывать соединения с узлами xTunnel. Своего адреса клиенту не задать, зато он
//! слушается `HTTPS_PROXY`. Поэтому поднимаем прокси только для этого компьютера: он выходит в сеть с адреса
//! настоящего адаптера, а если так не вышло, обычным путём.

use std::io;
use std::net::{IpAddr, SocketAddr};
use std::time::Duration;

use tokio::io::{copy_bidirectional, AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::net::{lookup_host, TcpListener, TcpSocket, TcpStream};
use tokio::task::JoinSet;
use tokio::time::timeout;
use tokio_util::sync::{CancellationToken, DropGuard};

use crate::system::adapters;

const CONNECT_WITHIN: Duration = Duration::from_secs(5);
const HEAD_WITHIN: Duration = Duration::from_secs(5);
const MAX_HEAD: u64 = 8 * 1024;
/// Клиенту нужен только HTTPS, для остального прокси закрыт.
const PORT: &str = ":443";

/// Работает, пока его держат.
pub struct Detour {
    /// Адрес для `HTTPS_PROXY`.
    pub address: String,
    _work: DropGuard,
}

impl Detour {
    pub async fn open() -> io::Result<Self> {
        let door = TcpListener::bind("127.0.0.1:0").await?;
        let address = format!("http://{}", door.local_addr()?);
        let stop = CancellationToken::new();
        tokio::spawn(stop.clone().run_until_cancelled_owned(welcome(door)));
        Ok(Self { address, _work: stop.drop_guard() })
    }
}

async fn welcome(door: TcpListener) {
    // Вместе с набором закрываются и начатые соединения.
    let mut guests = JoinSet::new();
    loop {
        tokio::select! {
            Ok((guest, _)) = door.accept() => drop(guests.spawn(serve(guest))),
            Some(_) = guests.join_next() => {}
        }
    }
}

async fn serve(guest: TcpStream) -> io::Result<()> {
    let mut guest = BufReader::new(guest);
    let target = timeout(HEAD_WITHIN, read_target(&mut guest)).await??;
    let Some(target) = target else { return guest.write_all(b"HTTP/1.1 403 Forbidden\r\n\r\n").await };
    match reach(&target).await {
        Ok(mut site) => {
            guest.write_all(b"HTTP/1.1 200 OK\r\n\r\n").await?;
            copy_bidirectional(&mut guest, &mut site).await.map(drop)
        }
        Err(_) => guest.write_all(b"HTTP/1.1 502 Bad Gateway\r\n\r\n").await,
    }
}

/// Куда просят соединить. `None`: сюда с таким не ходят.
async fn read_target(guest: &mut BufReader<TcpStream>) -> io::Result<Option<String>> {
    let mut head = guest.take(MAX_HEAD);
    let mut first = String::new();
    head.read_line(&mut first).await?;
    let mut line = String::new();
    while head.read_line(&mut line).await? > 0 && line != "\r\n" {
        line.clear();
    }
    let mut words = first.split(' ');
    let target = (words.next() == Some("CONNECT")).then(|| words.next()).flatten();
    Ok(target.filter(|target| target.ends_with(PORT)).map(str::to_owned))
}

async fn reach(target: &str) -> io::Result<TcpStream> {
    let sites: Vec<SocketAddr> = lookup_host(target).await?.collect();
    let real = adapters::addresses().into_iter().map(IpAddr::V4).find(|address| !address.is_loopback());
    if let Some(real) = real {
        for site in sites.iter().filter(|site| site.is_ipv4()) {
            if let Ok(Ok(stream)) = timeout(CONNECT_WITHIN, connect_from(real, *site)).await {
                return Ok(stream);
            }
        }
    }
    timeout(CONNECT_WITHIN, TcpStream::connect(&sites[..])).await?
}

async fn connect_from(real: IpAddr, site: SocketAddr) -> io::Result<TcpStream> {
    let socket = TcpSocket::new_v4()?;
    socket.bind(SocketAddr::new(real, 0))?;
    socket.connect(site).await
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn ask(request: &str) -> String {
        let detour = Detour::open().await.unwrap();
        let mut stream = TcpStream::connect(detour.address.trim_start_matches("http://")).await.unwrap();
        stream.write_all(request.as_bytes()).await.unwrap();
        let mut answer = String::new();
        stream.read_to_string(&mut answer).await.unwrap();
        answer
    }

    #[tokio::test]
    async fn only_https_is_let_through() {
        for request in ["GET http://example.com/ HTTP/1.1\r\n\r\n", "CONNECT 127.0.0.1:22 HTTP/1.1\r\nHost: a\r\n\r\n", "\r\n\r\n"] {
            assert!(ask(request).await.starts_with("HTTP/1.1 403"), "{request}");
        }
    }

    #[tokio::test]
    async fn bytes_go_both_ways() {
        let site = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let target = site.local_addr().unwrap().to_string();
        let echo = tokio::spawn(async move {
            let (mut guest, _) = site.accept().await.unwrap();
            let mut word = [0; 4];
            guest.read_exact(&mut word).await.unwrap();
            guest.write_all(&word).await.unwrap();
        });
        // Обычным путём сюда попадают и тогда, когда с настоящего адаптера не вышло.
        let mut stream = reach(&target).await.unwrap();
        stream.write_all(b"ping").await.unwrap();
        let mut word = [0; 4];
        stream.read_exact(&mut word).await.unwrap();
        assert_eq!(&word, b"ping");
        echo.await.unwrap();
    }

    #[tokio::test]
    async fn closes_with_its_owner() {
        let detour = Detour::open().await.unwrap();
        let address = detour.address.trim_start_matches("http://").to_owned();
        drop(detour);
        tokio::time::sleep(Duration::from_millis(100)).await;
        assert!(TcpStream::connect(address).await.is_err());
    }
}
