use std::io;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::ConnectInfo;
use hyper::server::conn::http1;
use hyper_util::rt::{TokioIo, TokioTimer};
use hyper_util::service::TowerToHyperService;
use tokio::net::{TcpListener, TcpStream};
use tokio_util::sync::CancellationToken;

use super::limits::{Guest, Guests};
use super::routes;
use crate::app::App;
use crate::journal::{self, Part};

/// Столько даём на заголовки запроса: дольше тянет только тот, кто занимает место нарочно.
const HEADERS_WITHIN: Duration = Duration::from_secs(10);
const PORTS_TO_TRY: u16 = 50;

/// Порт для телефонов. Открыт, пока сервер работает или ждёт отряд.
#[derive(Default)]
pub struct Door(Mutex<Option<Open>>);

struct Open {
    port: u16,
    closing: CancellationToken,
}

impl Door {
    pub fn port(&self) -> Option<u16> {
        self.0.lock().unwrap().as_ref().map(|open| open.port)
    }

    /// Открывает `port` или ближайший свободный после него. Уже открытую дверь не трогает.
    pub async fn open(&self, app: &Arc<App>, host: IpAddr, port: u16) -> io::Result<u16> {
        if let Some(port) = self.port() {
            return Ok(port);
        }
        let listener = listen(host, port).await?;
        let port = listener.local_addr()?.port();
        let closing = CancellationToken::new();
        *self.0.lock().unwrap() = Some(Open { port, closing: closing.clone() });
        tokio::spawn(closing.clone().run_until_cancelled_owned(accept(app.clone(), listener, closing)));
        journal::info(Part::Server, "door_open", "Ждём телефоны", &[("port", &port)]);
        Ok(port)
    }

    /// Обрывает и все нынешние соединения.
    pub fn close(&self) {
        if let Some(open) = self.0.lock().unwrap().take() {
            open.closing.cancel();
            journal::info(Part::Server, "door_closed", "Телефоны больше не ждём", &[]);
        }
    }
}

async fn listen(host: IpAddr, first: u16) -> io::Result<TcpListener> {
    let mut problem = None;
    for port in first..first.saturating_add(PORTS_TO_TRY) {
        match TcpListener::bind((host, port)).await {
            Ok(listener) => return Ok(listener),
            Err(error) => problem = Some(error),
        }
    }
    Err(problem.unwrap_or_else(|| io::ErrorKind::AddrInUse.into()))
}

async fn accept(app: Arc<App>, listener: TcpListener, closing: CancellationToken) {
    let guests = Arc::new(Guests::default());
    let routes = routes::router(app);
    loop {
        let (stream, from) = match listener.accept().await {
            Ok(accepted) => accepted,
            Err(error) => {
                // Обычно это закончились сокеты. Подождать полезнее, чем крутиться.
                journal::warn(Part::Server, "accept_failed", "Не вышло принять соединение", &[("why", &error)]);
                tokio::time::sleep(Duration::from_millis(200)).await;
                continue;
            }
        };
        let Some(guest) = guests.admit(from.ip()) else {
            journal::warn(Part::Server, "too_many", "Слишком много соединений", &[]);
            continue;
        };
        tokio::spawn(closing.clone().run_until_cancelled_owned(serve(routes.clone(), stream, from, guest)));
    }
}

async fn serve(routes: axum::Router, stream: TcpStream, from: SocketAddr, _guest: Guest) {
    let _ = stream.set_nodelay(true);
    let routes = routes.layer(axum::Extension(ConnectInfo(from)));
    // Ошибка здесь значит, что телефон ушёл или говорит не на HTTP. И то и другое обычное дело.
    let _ = http1::Builder::new()
        .timer(TokioTimer::new())
        .header_read_timeout(HEADERS_WITHIN)
        .serve_connection(TokioIo::new(stream), TowerToHyperService::new(routes))
        .with_upgrades()
        .await;
}
