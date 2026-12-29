//! Телефон без экрана: настоящее ядро и настоящий WebSocket. Для проверок и для `examples/phone.rs`.
#![allow(dead_code)]

use std::collections::{HashMap, VecDeque};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use futures_util::{SinkExt, StreamExt};
use meshmap_engine::{Action, Engine, Event, Fix, GameSnapshot, Now, Role};
use meshmap_server::seal::Seal;
use serde_json::{json, Value};
use tokio::net::TcpStream;
use tokio::time::{timeout, timeout_at, Instant as Deadline};
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::{connect_async, MaybeTlsStream, WebSocketStream};

/// Номер соединения с сервером. Меньшие номера заняты Bluetooth.
pub const SERVER_LINK: u32 = 1_000_000_000;
const BLUETOOTH_MTU: usize = 500;
const ANSWER_WITHIN: Duration = Duration::from_secs(2);

type Socket = WebSocketStream<MaybeTlsStream<TcpStream>>;

pub struct Phone {
    pub engine: Engine,
    socket: Option<Socket>,
    out: VecDeque<(u32, String)>,
    started: Instant,
    /// Каким ключом уже представились: после смены кода отряда надо представиться заново.
    greeted: Option<String>,
    /// Последние письма сервера по видам.
    pub letters: HashMap<String, Value>,
    pub letters_read: usize,
    pub pong: Option<i64>,
}

impl Phone {
    pub fn new(callsign: &str) -> Self {
        let engine = Engine::in_memory(Role::Phone).unwrap();
        let (letters, out) = (HashMap::new(), VecDeque::new());
        let mut phone = Self { engine, socket: None, out, started: Instant::now(), greeted: None, letters, letters_read: 0, pong: None };
        phone.event(Event::SetCallsign { callsign: callsign.into() });
        phone
    }

    pub fn event(&mut self, event: Event) {
        let outcome = self.engine.dispatch(event, self.now()).unwrap();
        assert_eq!(outcome.refusal, None);
        self.out.extend(outcome.actions.into_iter().filter_map(|action| match action {
            Action::Send { link, data } => Some((link, data)),
            _ => None,
        }));
    }

    pub fn game(&self) -> GameSnapshot {
        self.engine.snapshot(self.now()).unwrap().game.expect("телефон в игре")
    }

    pub fn walk(&mut self, lat: f64, lon: f64, heading: Option<f64>) {
        let speed = if heading.is_some() { 1.4 } else { 0.0 };
        self.event(Event::Fix(Fix { lat, lon, heading, course: heading, speed, accuracy: 5.0, gps_time_ms: None }));
    }

    pub fn seal(&self) -> Seal {
        Seal::new(&STANDARD.decode(self.game().server.unwrap().files_key).unwrap().try_into().unwrap())
    }

    /// Пробует все адреса по очереди, как телефон: первый мог пропасть вместе с туннелем. `false`: сервер не ответил.
    pub async fn connect(&mut self) -> bool {
        for address in self.game().server.unwrap().card.addresses {
            let address = format!("{address}/mesh").replacen("http", "ws", 1);
            if let Ok(Ok((socket, _))) = timeout(ANSWER_WITHIN, connect_async(address)).await {
                self.socket = Some(socket);
                break;
            }
        }
        if !self.is_connected() {
            return false;
        }
        self.greeted = None;
        self.event(Event::LinkUp { link: SERVER_LINK, outgoing: true, mtu: 16_000, server: true });
        self.talk(Duration::from_millis(1)).await;
        true
    }

    pub fn is_connected(&self) -> bool {
        self.socket.is_some()
    }

    pub fn disconnect(&mut self) {
        if self.socket.take().is_some() {
            self.event(Event::LinkDown { link: SERVER_LINK });
        }
    }

    pub async fn ping(&mut self, number: i64) {
        let note = json!({ "ping": number }).to_string();
        self.write(Message::Text(note.into())).await;
    }

    /// Карты, которые сервер сейчас предлагает отряду.
    pub fn maps(&self) -> &[Value] {
        self.letters.get("maps").and_then(|letter| letter["maps"].as_array()).map_or(&[], Vec::as_slice)
    }

    /// Просит файл карты, начиная с части `from`.
    pub async fn ask_file(&self, id: &str, from: u32) -> reqwest::Response {
        let address = self.game().server.unwrap().card.addresses.remove(0);
        reqwest::Client::new().get(format!("{address}/files/{id}?from={from}")).send().await.unwrap()
    }

    /// Скачивает карту с части `from` до конца. `None`: части не открылись.
    pub async fn download(&self, id: &str, from: u32) -> Option<Vec<u8>> {
        let sealed = self.ask_file(id, from).await.error_for_status().ok()?.bytes().await.ok()?;
        open_file(&self.seal(), &sealed, from)
    }

    /// Обменивается с сервером столько времени, сколько сказано.
    pub async fn talk(&mut self, time: Duration) {
        let end = Deadline::now() + time;
        self.event(Event::Tick);
        loop {
            self.greet().await;
            self.flush().await;
            let Some(socket) = &mut self.socket else { return };
            match timeout_at(end, socket.next()).await {
                Err(_) => return,
                Ok(Some(Ok(message))) => self.read(message),
                Ok(_) => return self.disconnect(),
            }
        }
    }

    fn read(&mut self, message: Message) {
        match message {
            Message::Binary(packet) => self.event(Event::Packet { link: SERVER_LINK, data: STANDARD.encode(packet) }),
            Message::Text(text) => {
                let note: Value = serde_json::from_str(&text).unwrap();
                self.pong = note["pong"].as_i64().or(self.pong);
                let sealed = note["sealed"].as_str().map(|sealed| STANDARD.decode(sealed).unwrap());
                if let Some(plain) = sealed.and_then(|sealed| self.seal().open(&sealed)) {
                    let letter: Value = serde_json::from_slice(&plain).unwrap();
                    self.letters_read += 1;
                    self.letters.insert(letter["type"].as_str().unwrap().into(), letter);
                }
            }
            _ => {}
        }
    }

    async fn greet(&mut self) {
        let game = self.game();
        let Some(server) = game.server.filter(|_| self.socket.is_some()) else { return };
        if self.greeted.as_ref() == Some(&server.files_key) {
            return;
        }
        let hello = json!({ "type": "hello", "player": game.me, "device": "симулятор", "system": "без Android", "app": "0" });
        let sealed = STANDARD.encode(self.seal().close(hello.to_string().as_bytes()));
        self.greeted = Some(server.files_key);
        self.write(Message::Text(json!({ "sealed": sealed }).to_string().into())).await;
    }

    async fn flush(&mut self) {
        let (to_server, rest) = std::mem::take(&mut self.out).into_iter().partition(|(link, _)| *link == SERVER_LINK);
        self.out = rest;
        let to_server: VecDeque<(u32, String)> = to_server;
        for (_, data) in to_server {
            self.write(Message::Binary(STANDARD.decode(data).unwrap().into())).await;
        }
    }

    async fn write(&mut self, message: Message) {
        let Some(socket) = &mut self.socket else { return };
        if socket.send(message).await.is_err() {
            self.disconnect();
        }
    }

    fn now(&self) -> Now {
        let unix_ms = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as u64;
        Now { unix_ms, steady_ms: self.started.elapsed().as_millis() as u64 }
    }
}

/// Собирает части файла, первая из них под номером `from`.
pub fn open_file(seal: &Seal, mut sealed: &[u8], from: u32) -> Option<Vec<u8>> {
    let mut plain = Vec::new();
    for number in from.. {
        let length = u32::from_be_bytes(sealed.get(..4)?.try_into().unwrap()) as usize;
        let (part, rest) = sealed[4..].split_at_checked(length)?;
        plain.extend(seal.open_part(number, rest.is_empty(), part)?);
        if rest.is_empty() {
            break;
        }
        sealed = rest;
    }
    Some(plain)
}

/// Соединяет два телефона «по Bluetooth». `link` у обоих один и тот же.
pub fn pair(first: &mut Phone, second: &mut Phone, link: u32) {
    first.event(Event::LinkUp { link, outgoing: true, mtu: BLUETOOTH_MTU, server: false });
    second.event(Event::LinkUp { link, outgoing: false, mtu: BLUETOOTH_MTU, server: false });
}

/// Передаёт всё, что телефоны хотят сказать друг другу по соединению `link`.
pub fn exchange(first: &mut Phone, second: &mut Phone, link: u32) {
    for _ in 0..50 {
        let (from_first, from_second) = (take(first, link), take(second, link));
        if from_first.is_empty() && from_second.is_empty() {
            return;
        }
        from_first.into_iter().for_each(|data| second.event(Event::Packet { link, data }));
        from_second.into_iter().for_each(|data| first.event(Event::Packet { link, data }));
    }
}

fn take(phone: &mut Phone, link: u32) -> Vec<String> {
    let (ours, rest): (VecDeque<_>, VecDeque<_>) = std::mem::take(&mut phone.out).into_iter().partition(|(to, _)| *to == link);
    phone.out = rest;
    ours.into_iter().map(|(_, data)| data).collect()
}
