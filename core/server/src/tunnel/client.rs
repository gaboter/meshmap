use std::collections::VecDeque;
use std::path::Path;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use meshmap_crypto::random_bytes;
use reqwest::{header, StatusCode};
use tokio::io::{AsyncBufReadExt, BufReader, Lines};
use tokio::process::{Child, ChildStderr, ChildStdout, Command};
use tokio::task::JoinHandle;
use tokio::time::timeout;

use super::detour::Detour;
use crate::system::job::Leash;
use crate::web;

const REGISTER_WITHIN: Duration = Duration::from_secs(60);
const ADDRESS_WITHIN: Duration = Duration::from_secs(60);
const CHECK_WITHIN: Duration = Duration::from_secs(15);
/// Сообщения клиента нужны только для объяснения, поэтому храним последние строки.
const LAST_LINES: usize = 40;
/// Столько знаков объяснения попадает в журнал.
const EXPLANATION: usize = 300;
const SITE: &str = "https://xtunnel.ru";
const NO_WINDOW: u32 = 0x0800_0000;

#[derive(Debug)]
pub enum Trouble {
    /// Ключ не подошёл или занят другим компьютером.
    BadKey(String),
    Other(String),
}

impl Trouble {
    pub fn is_bad_key(&self) -> bool {
        matches!(self, Self::BadKey(_))
    }

    /// Причина для журнала: конец сообщений, потому что начинаются они с приветствия.
    /// Клиент повторяет в них ключ и адреса, поэтому вырезаем и то и другое.
    pub fn explain(&self, key: &str) -> String {
        let (Self::BadKey(text) | Self::Other(text)) = self;
        let text = text.replace(key, "<ключ>");
        let words: Vec<_> = text.split_whitespace().map(|word| if word.contains("://") { "<адрес>" } else { word }).collect();
        let text = words.join(" ");
        let extra = text.chars().count().saturating_sub(EXPLANATION);
        text.chars().skip(extra).collect()
    }
}

impl From<std::io::Error> for Trouble {
    fn from(error: std::io::Error) -> Self {
        Self::Other(error.to_string())
    }
}

fn run(program: &Path, detour: &Detour) -> Command {
    let mut command = Command::new(program);
    command.env("HTTPS_PROXY", &detour.address).env("NO_PROXY", "localhost,127.0.0.1");
    command.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped()).creation_flags(NO_WINDOW).kill_on_drop(true);
    command
}

/// Привязывает ключ к этому компьютеру.
pub async fn register(program: &Path, key: &str, detour: &Detour) -> Result<(), Trouble> {
    let done = timeout(REGISTER_WITHIN, run(program, detour).arg("register").arg(key).output())
        .await
        .map_err(|_| Trouble::Other("xTunnel слишком долго проверяет ключ".into()))??;
    let output = String::from_utf8_lossy(&[done.stdout, done.stderr].concat()).into_owned();
    // Единственный признак успеха, который описан в документации.
    if output.contains("Registration successful") {
        return Ok(());
    }
    // Без интернета ключ тоже «не подходит», но человек в этом не виноват.
    let client = web::client().timeout(CHECK_WITHIN).build().map_err(|error| Trouble::Other(web::explain(error)))?;
    let offline = std::env::var_os(super::download::STAND_IN).is_none() && client.get(SITE).send().await.is_err();
    Err(if offline { Trouble::Other("сайт xTunnel не отвечает".into()) } else { Trouble::BadKey(output) })
}

/// Работающий туннель.
pub struct Client {
    pub address: String,
    child: Child,
    lines: Lines<BufReader<ChildStdout>>,
    messages: Messages,
    http: reqwest::Client,
    _leash: Option<Leash>,
}

impl Client {
    pub async fn start(program: &Path, port: u16, detour: &Detour) -> Result<Self, Trouble> {
        let mut child = run(program, detour).args(["http", &port.to_string(), "--output-mode", "plain"]).spawn()?;
        let leash = child.raw_handle().map(Leash::tie);
        let mut lines = BufReader::new(child.stdout.take().expect("вывод перехвачен выше")).lines();
        let mut messages = Messages::listen(child.stderr.take().expect("вывод перехвачен выше"));
        let address = tokio::select! {
            address = timeout(ADDRESS_WITHIN, find_address(&mut lines)) => address.ok().flatten(),
            _ = child.wait() => None,
        };
        // Соединение для проверки WebSocket бывает только у HTTP/1.1.
        let way = reqwest::Proxy::https(&detour.address).map_err(|error| Trouble::Other(web::explain(error)))?;
        let http = web::client().proxy(way).http1_only().timeout(CHECK_WITHIN).redirect(reqwest::redirect::Policy::none()).build();
        let http = http.map_err(|error| Trouble::Other(web::explain(error)))?;
        match address {
            Some(address) => Ok(Self { address, child, lines, messages, http, _leash: leash }),
            None => {
                let _ = child.start_kill();
                Err(messages.trouble().await)
            }
        }
    }

    /// Ждёт, пока клиент закроется сам.
    pub async fn end(&mut self) -> Trouble {
        // Вывод надо забирать, иначе клиент встанет, когда заполнится труба.
        while let Ok(Some(_)) = self.lines.next_line().await {}
        let _ = self.child.wait().await;
        self.messages.trouble().await
    }

    /// Открывает свой адрес снаружи, как это сделает телефон. Возвращает задержку в миллисекундах.
    pub async fn check(&self) -> Result<u64, Trouble> {
        let failed = |error| Trouble::Other(web::explain(error));
        let started = Instant::now();
        let answer = self.http.get(&self.address).send().await.map_err(failed)?;
        let delay = started.elapsed().as_millis() as u64;
        if !answer.text().await.map_err(failed)?.contains("meshmap://open") {
            return Err(Trouble::Other("по адресу туннеля отвечает не наш сервер".into()));
        }
        let key = STANDARD.encode(random_bytes::<16>());
        let request = self.http.get(format!("{}/mesh", self.address)).header(header::CONNECTION, "Upgrade").header(header::UPGRADE, "websocket");
        let request = request.header(header::SEC_WEBSOCKET_VERSION, "13").header(header::SEC_WEBSOCKET_KEY, key);
        match request.send().await.map_err(failed)?.status() {
            StatusCode::SWITCHING_PROTOCOLS => Ok(delay),
            other => Err(Trouble::Other(format!("туннель не пропускает WebSocket, ответ {}", other.as_u16()))),
        }
    }
}

async fn find_address(lines: &mut Lines<BufReader<ChildStdout>>) -> Option<String> {
    while let Ok(Some(line)) = lines.next_line().await {
        if let Some(address) = address_in(&line) {
            return Some(address);
        }
    }
    None
}

/// Клиент 4.4 печатает в stdout `XTUNNEL_PUBLIC_URL=https://…`. В документации вид строки не описан, поэтому ищем адрес в любом месте.
fn address_in(line: &str) -> Option<String> {
    let word = line.split(|sign: char| sign.is_whitespace() || matches!(sign, '"' | '<' | '>' | '=')).find(|word| word.starts_with("https://") || word.starts_with("http://"))?;
    let address = reqwest::Url::parse(word).ok().filter(|address| address.host_str().is_some())?;
    Some(address.origin().ascii_serialization())
}

/// Последние сообщения клиента. Читать их надо всё время: иначе труба заполнится и клиент встанет.
struct Messages {
    last: Arc<Mutex<VecDeque<String>>>,
    reading: JoinHandle<()>,
}

impl Messages {
    fn listen(errors: ChildStderr) -> Self {
        let last = Arc::new(Mutex::new(VecDeque::new()));
        let kept = last.clone();
        let reading = tokio::spawn(async move {
            let mut lines = BufReader::new(errors).split(b'\n');
            while let Ok(Some(line)) = lines.next_segment().await {
                let mut kept = kept.lock().unwrap();
                if kept.len() == LAST_LINES {
                    kept.pop_front();
                }
                kept.push_back(String::from_utf8_lossy(&line).trim().to_owned());
            }
        });
        Self { last, reading }
    }

    /// Почему клиент закрылся.
    async fn trouble(&mut self) -> Trouble {
        let _ = timeout(Duration::from_secs(2), &mut self.reading).await;
        let text = Vec::from(std::mem::take(&mut *self.last.lock().unwrap())).join("\n");
        if text.contains("No licenses available") {
            return Trouble::BadKey(text);
        }
        Trouble::Other(if text.is_empty() { "xTunnel закрылся молча".into() } else { text })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn address_is_found_in_the_line() {
        for (line, address) in [
            ("https://abc-1.xtunnel.ru", Some("https://abc-1.xtunnel.ru")),
            ("https://abc-1.xtunnel.ru/ -> http://localhost:47800", Some("https://abc-1.xtunnel.ru")),
            ("XTUNNEL_PUBLIC_URL=https://abc-1.tunnel4.com", Some("https://abc-1.tunnel4.com")),
            ("XTUNNEL_SESSION_ID=abc-1", None),
            ("Connecting...", None),
            ("https://", None),
        ] {
            assert_eq!(address_in(line).as_deref(), address, "{line}");
        }
    }

    #[test]
    fn key_never_leaves_in_the_explanation() {
        let trouble = Trouble::BadKey("license ABC-123 is used by another device".into());
        assert_eq!(trouble.explain("ABC-123"), "license <ключ> is used by another device");
    }

    #[test]
    fn explanation_keeps_the_end_and_hides_addresses() {
        let trouble = Trouble::Other(format!("{} Failed to call https://my.tunnel4.com/x: no SSL", "привет ".repeat(100)));
        let text = trouble.explain("ключ-1");
        assert!(text.ends_with("Failed to call <адрес> no SSL"), "{text}");
        assert_eq!(text.chars().count(), EXPLANATION);
    }

    /// Настоящий туннель к запущенному серверу. Путь к привязанному клиенту xTunnel берётся из `MESHMAP_REAL_XTUNNEL`.
    #[tokio::test]
    #[ignore = "нужны интернет, ключ xTunnel и запущенный сервер"]
    async fn real_tunnel_answers() {
        let program = std::env::var_os("MESHMAP_REAL_XTUNNEL").expect("путь к xtunnel.exe");
        let detour = Detour::open().await.unwrap();
        let client = Client::start(Path::new(&program), 47800, &detour).await.map_err(|trouble| trouble.explain("ключ")).unwrap();
        let delay = client.check().await.map_err(|trouble| trouble.explain("ключ")).unwrap();
        println!("ответ через интернет: {delay} мс");
    }
}
