//! Симулятор: много телефонов с настоящим ядром и ненадёжным радио между ними.

// Каждому файлу с тестами нужна своя часть симулятора.
#![allow(dead_code)]

use std::collections::{HashMap, HashSet, VecDeque};

use meshmap_crypto::Code;
use meshmap_engine::{Action, Engine, Event, Fix, GameSnapshot, Now, PlayerSnapshot, Role};
use meshmap_proto::ServerCard;

pub const ALIVE: u16 = 0;
pub const WOUNDED: u16 = 1;
pub const DEAD: u16 = 2;
pub const START_MS: u64 = 1_766_600_000_000;
/// 512 байт за 50 мс: около 10 КБ/с.
pub const PACKET_MS: u64 = 50;
const MTU: usize = 512;
/// Место компьютера: далеко от всех, поэтому по Bluetooth его не слышно.
const COMPUTER: f64 = 1e6;

/// Предсказуемая случайность: ошибка всегда повторяется с тем же зерном.
pub struct Dice(u64);

impl Dice {
    pub fn roll(&mut self, percent: u64) -> bool {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        self.0 % 100 < percent
    }
}

pub struct Phone {
    pub engine: Engine,
    pub radio: Option<u32>,
    /// Координата вдоль прямой, метры.
    pub x: f64,
}

pub struct Net {
    pub phones: Vec<Phone>,
    /// Номер соединения -> (кто, у кого, парный номер).
    pub links: HashMap<u32, (usize, usize, u32)>,
    /// Соединения с сервером: от расстояния не зависят.
    pub cables: HashSet<u32>,
    pub air: VecDeque<(usize, u32, String)>,
    pub next_link: u32,
    pub range: f64,
    pub loss_percent: u64,
    pub clock_ms: u64,
    pub dice: Dice,
    pub max_links: usize,
    /// Сколько раз телефоны соединялись.
    pub opened: usize,
    /// Сколько пакетов скопилось у одного соединения в [`Net::run_slowly`].
    pub longest_queue: usize,
    /// Кто-то по дороге портит пакеты.
    pub tampering: bool,
}

impl Net {
    pub fn new(positions: &[f64], range: f64, loss_percent: u64) -> Self {
        let mut net = Net {
            phones: Vec::new(),
            links: HashMap::new(),
            cables: HashSet::new(),
            air: VecDeque::new(),
            next_link: 1,
            range,
            loss_percent,
            clock_ms: 0,
            dice: Dice(0x9E37_79B9_7F4A_7C15),
            max_links: 0,
            opened: 0,
            longest_queue: 0,
            tampering: false,
        };
        for &x in positions {
            net.phones.push(Phone { engine: Engine::in_memory(Role::Phone).unwrap(), radio: None, x });
        }
        for index in 0..positions.len() {
            net.send(index, Event::SetCallsign { callsign: format!("Боец {index}") });
        }
        net.send(0, Event::CreateSquad { name: "тест".into(), duration_secs: 86_400 });
        let code = net.game(0).code;
        for index in 1..positions.len() {
            net.send(index, Event::JoinSquad { code: code.clone() });
        }
        net
    }

    pub fn now(&self) -> Now {
        Now { unix_ms: START_MS + self.clock_ms, steady_ms: 1_000 + self.clock_ms }
    }

    pub fn game(&self, phone: usize) -> GameSnapshot {
        self.phones[phone].engine.snapshot(self.now()).unwrap().game.unwrap()
    }

    pub fn send(&mut self, phone: usize, event: Event) {
        let now = self.now();
        let outcome = self.phones[phone].engine.dispatch(event, now).unwrap();
        for action in outcome.actions {
            match action {
                Action::StartRadio { me, .. } => self.phones[phone].radio = Some(me),
                Action::StopRadio => self.phones[phone].radio = None,
                Action::Connect { peer } => self.connect(phone, peer),
                Action::Disconnect { link } => self.disconnect(link),
                Action::Send { link, data } => self.air.push_back((phone, link, data)),
            }
        }
    }

    pub fn hears(&self, a: usize, b: usize) -> bool {
        a != b
            && self.phones[a].radio.is_some()
            && self.phones[b].radio.is_some()
            && (self.phones[a].x - self.phones[b].x).abs() <= self.range
    }

    /// Сигнал слабеет на 6 дБ при каждом удвоении расстояния.
    fn rssi(&self, a: usize, b: usize) -> i8 {
        let meters = (self.phones[a].x - self.phones[b].x).abs().max(1.0);
        (-45.0 - 20.0 * meters.log10()).max(-100.0) as i8
    }

    pub fn connect(&mut self, from: usize, peer: u32) {
        let target = (0..self.phones.len()).find(|index| self.phones[*index].radio == Some(peer));
        match target.filter(|to| self.hears(from, *to)) {
            Some(to) => {
                self.opened += 1;
                let (mine, theirs) = (self.next_link, self.next_link + 1);
                self.next_link += 2;
                self.links.insert(mine, (from, to, theirs));
                self.links.insert(theirs, (to, from, mine));
                self.send(to, Event::LinkUp { link: theirs, outgoing: false, mtu: MTU, server: false });
                self.send(from, Event::LinkUp { link: mine, outgoing: true, mtu: MTU, server: false });
            }
            None => self.send(from, Event::ConnectFailed { peer }),
        }
    }

    /// Физический канал между двумя телефонами один. Кто бы ни закрыл своё соединение, рвутся все.
    pub fn disconnect(&mut self, link: u32) {
        let Some(&(a, b, _)) = self.links.get(&link) else { return };
        let mut shared: Vec<(u32, usize)> = self
            .links
            .iter()
            .filter(|(_, (from, to, _))| (*from, *to) == (a, b) || (*from, *to) == (b, a))
            .map(|(link, (from, _, _))| (*link, *from))
            .collect();
        shared.sort_unstable();
        shared.iter().for_each(|(link, _)| {
            self.links.remove(link);
        });
        shared.into_iter().for_each(|(link, owner)| self.send(owner, Event::LinkDown { link }));
    }

    pub fn deliver(&mut self) {
        for _ in 0..self.air.len() {
            let (_, link, mut data) = self.air.pop_front().unwrap();
            if self.tampering && data.len() > 600 {
                data.replace_range(300..304, "AAAA");
            }
            if let Some(&(_, to, twin)) = self.links.get(&link) {
                if !self.dice.roll(self.loss_percent) {
                    self.send(to, Event::Packet { link: twin, data });
                }
            }
        }
    }

    pub fn step(&mut self) {
        self.clock_ms += 1_000;
        self.live();
        (0..6).for_each(|_| self.deliver());
        self.count_links();
    }

    /// Радио с настоящей скоростью: за [`PACKET_MS`] каждое соединение передаёт один пакет в каждую сторону.
    pub fn run_slowly(&mut self, seconds: u64) {
        for _ in 0..seconds * 1_000 / PACKET_MS {
            self.crawl();
        }
    }

    pub fn crawl(&mut self) {
        self.clock_ms += PACKET_MS;
        if self.clock_ms % 1_000 == 0 {
            self.live();
        }
        let mut queues: HashMap<u32, usize> = HashMap::new();
        let (now, later) = std::mem::take(&mut self.air).into_iter().partition(|(_, link, _)| {
            let queue = queues.entry(*link).or_default();
            *queue += 1;
            *queue == 1
        });
        self.longest_queue = self.longest_queue.max(queues.values().copied().max().unwrap_or(0));
        self.air = now;
        self.deliver();
        // Ответы встают в очередь за тем, что уже ждёт.
        let replies = std::mem::replace(&mut self.air, later);
        self.air.extend(replies);
        self.count_links();
    }

    /// Секунда жизни телефонов: слышат рекламу, получают место от GPS.
    fn live(&mut self) {
        let broken: Vec<u32> =
            self
            .links
            .iter()
            .filter(|(link, (a, b, _))| !self.cables.contains(link) && !self.hears(*a, *b))
            .map(|(link, _)| *link)
            .collect();
        broken.into_iter().for_each(|link| self.disconnect(link));
        for phone in 0..self.phones.len() {
            for other in 0..self.phones.len() {
                if self.clock_ms % 3_000 == 0 && self.hears(phone, other) {
                    let peer = self.phones[other].radio.unwrap();
                    self.send(phone, Event::PeerSeen { peer, rssi: Some(self.rssi(phone, other)) });
                }
            }
            if self.phones[phone].x == COMPUTER {
                self.send(phone, Event::Tick);
                continue;
            }
            let lat = 60.0 + self.phones[phone].x / 111_195.0;
            let fix = Fix { lat, lon: 30.0, heading: None, course: None, speed: 0.0, accuracy: 5.0, gps_time_ms: None };
            self.send(phone, Event::Fix(fix));
            self.send(phone, Event::Tick);
        }
    }

    fn count_links(&mut self) {
        let busiest = (0..self.phones.len())
            .map(|phone| self.links.values().filter(|(owner, ..)| *owner == phone).count())
            .max();
        self.max_links = self.max_links.max(busiest.unwrap_or(0));
    }

    pub fn run(&mut self, seconds: u32) {
        (0..seconds).for_each(|_| self.step());
    }

    pub fn everyone_sees_everyone(&self) -> bool {
        (0..self.phones.len()).all(|phone| {
            let players = self.game(phone).players;
            players.len() == self.phones.len() && players.iter().all(|p| p.place.is_some() && p.callsign.is_some())
        })
    }

    pub fn seen_by(&self, phone: usize, player: usize) -> PlayerSnapshot {
        let id = self.game(player).me;
        self.game(phone).players.into_iter().find(|p| p.id == id).unwrap()
    }
}

/// Код, который показывает компьютер без отряда.
pub fn computer(address: &str) -> String {
    let server = ServerCard { key: [3; 32], name: "Штаб".into(), addresses: vec![address.into()] };
    Code { invite: None, server: Some(server) }.encode()
}

impl Net {
    /// Ставит компьютер последним, далеко от всех: телефонам он доступен только через сервер.
    pub fn add_computer(&mut self) -> usize {
        let code = self.game(0).code;
        self.phones.push(Phone { engine: Engine::in_memory(Role::Server).unwrap(), radio: None, x: COMPUTER });
        let index = self.phones.len() - 1;
        self.send(index, Event::SetCallsign { callsign: "Штаб".into() });
        self.send(index, Event::JoinSquad { code });
        self.send(index, Event::AnnounceServer { code: computer("http://10.0.0.2") });
        self.phones[index].radio = None;
        index
    }

    pub fn plug_in(&mut self, phone: usize, computer: usize) -> u32 {
        let (mine, theirs) = (self.next_link, self.next_link + 1);
        self.next_link += 2;
        self.links.insert(mine, (phone, computer, theirs));
        self.links.insert(theirs, (computer, phone, mine));
        self.cables.insert(mine);
        self.cables.insert(theirs);
        self.send(computer, Event::LinkUp { link: theirs, outgoing: false, mtu: 16_000, server: true });
        self.send(phone, Event::LinkUp { link: mine, outgoing: true, mtu: 16_000, server: true });
        mine
    }
}
