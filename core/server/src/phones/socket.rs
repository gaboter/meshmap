use std::net::IpAddr;
use std::sync::Arc;
use std::time::{Duration, Instant};

use axum::extract::ws::{Message, WebSocket};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use meshmap_engine::Event;
use serde::{Deserialize, Serialize};
use tokio::sync::mpsc;
use tokio::time::timeout;

use super::limits::Throttle;
use super::{Out, MTU};
use crate::app::App;
use crate::journal::{self, Part};

/// Самая большая запись ядра меньше. Остальное не от нас.
pub const MAX_MESSAGE: usize = 64 * 1024;
/// Телефон отзывается каждые 15 секунд.
const SILENCE: Duration = Duration::from_secs(60);
const SEND_WITHIN: Duration = Duration::from_secs(30);
/// Обычный телефон шлёт несколько сообщений в секунду, а при встрече разом отдаёт всё, что накопил.
const MESSAGES_PER_SECOND: f64 = 200.0;
const MESSAGES_AT_ONCE: f64 = 3_000.0;
const BYTES_PER_SECOND: f64 = 512.0 * 1024.0;
const BYTES_AT_ONCE: f64 = 16.0 * 1024.0 * 1024.0;
const MAX_NAME: usize = 100;

/// Текстовое сообщение. Заполнено ровно одно поле.
#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
struct Note {
    #[serde(skip_serializing_if = "Option::is_none")]
    ping: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pong: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    sealed: Option<String>,
}

/// Что телефон присылает запечатанным.
#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase")]
enum Letter {
    Hello(Hello),
}

#[derive(Deserialize)]
struct Hello {
    player: u32,
    #[serde(default)]
    device: String,
    #[serde(default)]
    system: String,
    #[serde(default)]
    app: String,
}

fn note(note: Note) -> String {
    serde_json::to_string(&note).expect("строки и числа всегда становятся JSON")
}

/// Одно соединение от начала до конца.
pub async fn talk(app: Arc<App>, socket: WebSocket, from: IpAddr) {
    let by_link = app.came_by_link(from);
    let (link, outbox) = app.phones.add(from, by_link);
    let started = Instant::now();
    app.core.tell(Event::LinkUp { link, outgoing: false, mtu: MTU, server: true }).await;

    let mut line = Line { app: &app, socket, link, by_link, player: None, heard: false };
    let why = line.run(outbox).await;
    let player = line.player.map(|player| player.to_string()).unwrap_or_default();

    app.phones.remove(link);
    app.core.tell(Event::LinkDown { link }).await;
    let seconds = started.elapsed().as_secs();
    // Проверка туннеля приходит, молчит и сразу уходит. В журнале ей делать нечего.
    if !line.heard && seconds == 0 {
        return;
    }
    journal::info(Part::Server, "phone_down", "Телефон отключился", &[("link", &link), ("player", &player), ("why", &why), ("seconds", &seconds)]);
}

struct Line<'a> {
    app: &'a App,
    socket: WebSocket,
    link: u32,
    by_link: bool,
    player: Option<u32>,
    /// Прислал хоть что-нибудь.
    heard: bool,
}

impl Line<'_> {
    /// Работает до обрыва и возвращает его причину.
    async fn run(&mut self, mut outbox: mpsc::Receiver<Out>) -> &'static str {
        let mut messages = Throttle::new(MESSAGES_PER_SECOND, MESSAGES_AT_ONCE);
        let mut bytes = Throttle::new(BYTES_PER_SECOND, BYTES_AT_ONCE);
        let mut heard = Instant::now();
        loop {
            tokio::select! {
                out = outbox.recv() => match out {
                    Some(Out::Send(message)) => if !self.send(message).await { return "не забирает данные" },
                    Some(Out::Close(why)) => return why,
                    None => return "сервер остановлен",
                },
                message = timeout(SILENCE.saturating_sub(heard.elapsed()), self.socket.recv()) => {
                    let message = match message {
                        Err(_) => return "молчит",
                        Ok(None) => return "закрыл соединение",
                        Ok(Some(Err(_))) => return "соединение оборвалось",
                        Ok(Some(Ok(message))) => message,
                    };
                    heard = Instant::now();
                    let size = size_of(&message);
                    if !messages.allow(1.0) || !bytes.allow(size as f64) {
                        return "шлёт слишком много";
                    }
                    self.app.phones.count(size, true, self.by_link);
                    if !std::mem::replace(&mut self.heard, true) {
                        let way = if self.by_link { "ссылка" } else { "Wi-Fi" };
                        journal::info(Part::Server, "phone_up", "Подключился телефон", &[("link", &self.link), ("way", &way)]);
                    }
                    if let Err(why) = self.read(message).await {
                        return why;
                    }
                }
            }
        }
    }

    async fn read(&mut self, message: Message) -> Result<(), &'static str> {
        match message {
            Message::Binary(packet) => {
                self.app.core.tell(Event::Packet { link: self.link, data: STANDARD.encode(packet) }).await;
            }
            Message::Text(text) => {
                let note = serde_json::from_str::<Note>(&text).unwrap_or_default();
                if let Some(ping) = note.ping {
                    self.say(Note { pong: Some(ping), ..Note::default() }).await?;
                }
                if let Some(Letter::Hello(hello)) = note.sealed.and_then(|sealed| self.open(&sealed)) {
                    self.greet(hello).await?;
                }
            }
            Message::Close(_) => return Err("закрыл соединение"),
            Message::Ping(_) | Message::Pong(_) => {}
        }
        Ok(())
    }

    /// Чужим ключом закрыто: у телефона старый код отряда. Новый ему передаст ядро.
    fn open(&self, sealed: &str) -> Option<Letter> {
        let plain = self.app.files_seal()?.open(&STANDARD.decode(sealed).ok()?)?;
        serde_json::from_slice(&plain).ok()
    }

    /// По ответу телефон узнаёт, что это действительно его сервер.
    async fn greet(&mut self, hello: Hello) -> Result<(), &'static str> {
        let short = |text: &str| text.chars().take(MAX_NAME).collect::<String>();
        let (device, system, version) = (short(&hello.device), short(&hello.system), short(&hello.app));
        let data: [(&str, &(dyn ToString + Sync)); 5] =
            [("link", &self.link), ("player", &hello.player), ("device", &device), ("system", &system), ("version", &version)];
        journal::info(Part::Server, "phone_hello", "Телефон представился", &data);
        self.player = Some(hello.player);
        self.app.phones.introduce(self.link, hello.player);
        for letter in self.app.letters() {
            if !self.send(Message::Text(letter.into())).await {
                return Err("не забирает данные");
            }
        }
        Ok(())
    }

    async fn say(&mut self, words: Note) -> Result<(), &'static str> {
        if self.send(Message::Text(note(words).into())).await { Ok(()) } else { Err("не забирает данные") }
    }

    async fn send(&mut self, message: Message) -> bool {
        self.app.phones.count(size_of(&message), false, self.by_link);
        matches!(timeout(SEND_WITHIN, self.socket.send(message)).await, Ok(Ok(())))
    }
}

fn size_of(message: &Message) -> usize {
    match message {
        Message::Text(text) => text.len(),
        Message::Binary(bytes) | Message::Ping(bytes) | Message::Pong(bytes) => bytes.len(),
        Message::Close(_) => 0,
    }
}
