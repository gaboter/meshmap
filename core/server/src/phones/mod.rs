//! Телефоны, которые подключены к серверу сами. Договор с ними в `docs/SERVER_PROTOCOL.md`.

mod door;
mod files;
mod letters;
mod limits;
mod logs;
mod routes;
mod socket;

use std::collections::{BTreeSet, HashMap};
use std::net::IpAddr;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};
use std::sync::Mutex;

use axum::body::Bytes;
use axum::extract::ws::{Message, Utf8Bytes};
use tokio::sync::{mpsc, watch};

pub use door::Door;
pub use letters::letters;

/// Больше любой записи ядра, резать их на части незачем.
const MTU: usize = 16_000;
/// Телефон, который не успевает забирать столько сообщений, всё равно отстал.
const OUTBOX: usize = 1024;

/// Кто сейчас на проводе. Ничего не знает ни об игре, ни о ключах.
pub struct Phones {
    links: Mutex<HashMap<u32, Phone>>,
    last_link: AtomicU32,
    came: Mutex<Came>,
    traffic: Traffic,
    changes: watch::Sender<()>,
}

struct Phone {
    outbox: mpsc::Sender<Out>,
    from: IpAddr,
    /// Номер игрока. `None`, пока телефон не представился.
    player: Option<u32>,
    by_link: bool,
}

/// Кто приходил с тех пор, как программа работает.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Came {
    pub by_wifi: bool,
    pub by_link: bool,
}

enum Out {
    Send(Message),
    Close(&'static str),
}

/// Сколько байт прошло с начала работы.
#[derive(Default)]
struct Traffic {
    sent: AtomicU64,
    received: AtomicU64,
    by_link: AtomicU64,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct TrafficNow {
    pub sent: u64,
    pub received: u64,
    /// Из них через ссылку, в обе стороны.
    pub by_link: u64,
}

impl Default for Phones {
    fn default() -> Self {
        Self { links: Mutex::default(), last_link: AtomicU32::new(0), came: Mutex::default(), traffic: Traffic::default(), changes: watch::channel(()).0 }
    }
}

impl Phones {
    /// Номера игроков, чьи телефоны подключены.
    pub fn players(&self) -> BTreeSet<u32> {
        self.links.lock().unwrap().values().filter_map(|phone| phone.player).collect()
    }

    /// Сколько телефонов пришло по ссылке, то есть через интернет.
    pub fn by_link(&self) -> usize {
        let links = self.links.lock().unwrap();
        links.values().filter(|phone| phone.by_link).filter_map(|phone| phone.player).collect::<BTreeSet<_>>().len()
    }

    pub fn came(&self) -> Came {
        *self.came.lock().unwrap()
    }

    pub fn traffic(&self) -> TrafficNow {
        let read = |counter: &AtomicU64| counter.load(Ordering::Relaxed);
        TrafficNow { sent: read(&self.traffic.sent), received: read(&self.traffic.received), by_link: read(&self.traffic.by_link) }
    }

    /// Меняется, когда кто-то подключился, представился или ушёл.
    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    pub fn send_packet(&self, link: u32, packet: Vec<u8>) {
        self.send(link, Message::Binary(Bytes::from(packet)));
    }

    /// Текст всем, кто уже представился.
    pub fn send_to_known(&self, text: &str) {
        let known: Vec<u32> =
            self.links.lock().unwrap().iter().filter(|(_, phone)| phone.player.is_some()).map(|(link, _)| *link).collect();
        let text = Utf8Bytes::from(text);
        known.into_iter().for_each(|link| self.send(link, Message::Text(text.clone())));
    }

    pub fn disconnect(&self, link: u32, why: &'static str) {
        if let Some(phone) = self.links.lock().unwrap().remove(&link) {
            let _ = phone.outbox.try_send(Out::Close(why));
        }
    }

    pub fn disconnect_all(&self) {
        self.links.lock().unwrap().clear();
        self.changes.send_replace(());
    }

    fn send(&self, link: u32, message: Message) {
        let Some(sent) = self.links.lock().unwrap().get(&link).map(|phone| phone.outbox.try_send(Out::Send(message))) else { return };
        if sent.is_err() {
            self.disconnect(link, "не успевает забирать данные");
        }
    }

    fn add(&self, from: IpAddr, by_link: bool) -> (u32, mpsc::Receiver<Out>) {
        let link = self.last_link.fetch_add(1, Ordering::Relaxed) + 1;
        let (outbox, messages) = mpsc::channel(OUTBOX);
        self.links.lock().unwrap().insert(link, Phone { outbox, from, player: None, by_link });
        (link, messages)
    }

    fn remove(&self, link: u32) {
        self.links.lock().unwrap().remove(&link);
        self.changes.send_replace(());
    }

    fn introduce(&self, link: u32, player: u32) {
        if let Some(phone) = self.links.lock().unwrap().get_mut(&link) {
            phone.player = Some(player);
            let mut came = self.came.lock().unwrap();
            *(if phone.by_link { &mut came.by_link } else { &mut came.by_wifi }) = true;
        }
        self.changes.send_replace(());
    }

    /// Кто сидит по этому адресу. `None`, если там никого или сразу несколько игроков.
    fn player_at(&self, from: IpAddr) -> Option<u32> {
        let links = self.links.lock().unwrap();
        let mut players = links.values().filter(|phone| phone.from == from).filter_map(|phone| phone.player).collect::<BTreeSet<_>>();
        players.pop_first().filter(|_| players.is_empty())
    }

    fn count(&self, bytes: usize, received: bool, by_link: bool) {
        let bytes = bytes as u64;
        let counter = if received { &self.traffic.received } else { &self.traffic.sent };
        counter.fetch_add(bytes, Ordering::Relaxed);
        if by_link {
            self.traffic.by_link.fetch_add(bytes, Ordering::Relaxed);
        }
    }
}
