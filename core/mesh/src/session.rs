use std::collections::{HashMap, HashSet, VecDeque};

use meshmap_crypto::{LinkNonce, LinkProof};
use meshmap_proto::{CellKey, CellKind, PlayerId, Record, Stamp};
use meshmap_state::World;

use crate::delay::Delay;
use crate::frame::{Frame, PROTOCOL};
use crate::packet::{Assembler, Splitter};
use crate::plan::priority;
use crate::Millis;

/// Номер соединения. Его выдаёт тот, кто управляет Bluetooth.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct LinkId(pub u32);

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum LinkQuality {
    Weak,
    Good,
}

/// Каким путём идёт соединение.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LinkKind {
    Bluetooth { outgoing: bool },
    /// Телефон и сервер через Wi-Fi или интернет.
    Server,
}

/// Кадров с записями без подтверждения. Не даёт завалить медленный канал.
const WINDOW: usize = 4;
const WIDE_WINDOW: usize = 32;
const HANDSHAKE_TIMEOUT: Millis = 15_000;
/// Пакет знакомства мог потеряться, тогда здороваемся ещё раз.
const HELLO_EVERY: Millis = 3_000;
/// Сводка соседа так и не дошла целиком: лучше прислать лишнее, чем молчать.
const DIGEST_TIMEOUT: Millis = 5_000;
/// Пока коды разные, раз в столько проверяем, не догнал ли сосед.
const PROOF_EVERY: Millis = 5_000;
/// Сосед с другим кодом занимает место недолго: записи о смене кода уходят за секунды.
const STRAGGLER_LIMIT: Millis = 30_000;
const PING_EVERY: Millis = 15_000;
const SILENCE_LIMIT: Millis = 50_000;
const GOOD_RSSI: i8 = -85;

struct Flight {
    seq: u16,
    sent_at: Millis,
    cells: Vec<(CellKey, Stamp)>,
}

/// Разговор с одним соседом.
pub(crate) struct Session {
    pub link: LinkId,
    pub kind: LinkKind,
    pub opened_at: Millis,
    peer: Option<PlayerId>,
    peer_nonce: Option<LinkNonce>,
    my_nonce: LinkNonce,
    ready_at: Option<Millis>,
    /// Последнее доказательство соседа, что у него есть код отряда.
    peer_code: Option<LinkProof>,
    /// Коды у нас одинаковые. Иначе говорим только о смене кода.
    in_step: bool,
    mtu: usize,
    splitter: Splitter,
    assembler: Assembler,
    /// Какие версии ячеек у соседа точно есть.
    known: HashMap<CellKey, Stamp>,
    peer_digest_complete: bool,
    flights: VecDeque<Flight>,
    delay: Delay,
    next_seq: u16,
    sent_at: HashMap<CellKey, Millis>,
    /// Всё важное уже отправлено.
    idle: bool,
    last_heard: Millis,
    last_spoke: Millis,
    rssi: Option<i8>,
    sent_bytes: u64,
    received_bytes: u64,
}

/// Что происходит в соединении. Нужно только экрану проверки связи.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LinkReport {
    /// `None`: сосед ещё не представился.
    pub peer: Option<PlayerId>,
    pub kind: LinkKind,
    pub in_step: bool,
    pub rssi: Option<i8>,
    pub age: Millis,
    pub sent_bytes: u64,
    pub received_bytes: u64,
}

/// Чем закончился разбор пакета.
pub(crate) enum Heard {
    Nothing,
    /// У соседа тот же код отряда, можно обмениваться всем.
    InStep,
    Records(Vec<Record>),
    Extra(Vec<u8>),
    /// Чужой или несовместимый телефон.
    Refused,
}

impl Session {
    pub fn new(link: LinkId, kind: LinkKind, mtu: usize, my_nonce: LinkNonce, now: Millis) -> Self {
        Self {
            link,
            kind,
            opened_at: now,
            peer: None,
            peer_nonce: None,
            my_nonce,
            ready_at: None,
            peer_code: None,
            in_step: false,
            mtu,
            splitter: Splitter::default(),
            assembler: Assembler::default(),
            known: HashMap::new(),
            peer_digest_complete: false,
            flights: VecDeque::new(),
            delay: Delay::default(),
            next_seq: 0,
            sent_at: HashMap::new(),
            idle: false,
            last_heard: now,
            last_spoke: now,
            rssi: None,
            sent_bytes: 0,
            received_bytes: 0,
        }
    }

    /// Сосед из моей игры. Код отряда у него может быть старым.
    pub fn known_peer(&self) -> Option<PlayerId> {
        self.peer.filter(|_| self.ready_at.is_some())
    }

    pub fn is_in_step(&self) -> bool {
        self.in_step
    }

    /// Соседу сейчас нечего отправить важнее карты.
    pub fn is_idle(&self) -> bool {
        self.in_step && self.idle
    }

    pub fn is_wide(&self) -> bool {
        self.kind == LinkKind::Server
    }

    /// Какие версии ячеек у соседа точно есть.
    pub fn into_known(self) -> HashMap<CellKey, Stamp> {
        self.known
    }

    pub fn report(&self, now: Millis) -> LinkReport {
        LinkReport {
            peer: self.known_peer(),
            kind: self.kind,
            in_step: self.in_step,
            rssi: self.rssi,
            age: now.saturating_sub(self.opened_at),
            sent_bytes: self.sent_bytes,
            received_bytes: self.received_bytes,
        }
    }

    pub fn quality(&self) -> LinkQuality {
        match self.rssi {
            Some(rssi) if rssi < GOOD_RSSI => LinkQuality::Weak,
            _ => LinkQuality::Good,
        }
    }

    pub fn set_rssi(&mut self, rssi: i8) {
        self.rssi = Some(smooth_rssi(self.rssi, rssi));
    }

    pub fn is_dead(&self, now: Millis) -> bool {
        let silence = now.saturating_sub(self.last_heard);
        silence > SILENCE_LIMIT
            || match self.ready_at {
                None => now.saturating_sub(self.opened_at) > HANDSHAKE_TIMEOUT,
                Some(ready_at) => !self.in_step && now.saturating_sub(ready_at) > STRAGGLER_LIMIT,
            }
    }

    pub fn hello(&mut self, me: PlayerId, now: Millis) -> Vec<Vec<u8>> {
        let nonce = self.my_nonce;
        self.pack(&Frame::Hello { protocol: PROTOCOL, player: me, nonce }, now)
    }

    pub fn hear(&mut self, packet: &[u8], world: &World, now: Millis, out: &mut Vec<Vec<u8>>) -> Heard {
        self.last_heard = now;
        self.received_bytes += packet.len() as u64;
        let Some(bytes) = self.assembler.push(packet) else { return Heard::Nothing };
        let Ok(frame) = Frame::decode(&bytes) else { return Heard::Nothing };
        match frame {
            Frame::Hello { protocol, player, nonce } => {
                if protocol != PROTOCOL || player == world.me() {
                    return Heard::Refused;
                }
                self.peer = Some(player);
                self.peer_nonce = Some(nonce);
                self.send_proof(world, false, now, out);
                Heard::Nothing
            }
            Frame::Proof { member, code, answer } => {
                // Приветствие соседа потерялось. Он поздоровается ещё раз.
                let (Some(peer), Some(nonce)) = (self.peer, self.peer_nonce) else { return Heard::Nothing };
                if !world.network().check_link_proof(peer, &nonce, &self.my_nonce, &member) {
                    return Heard::Refused;
                }
                if answer {
                    self.send_proof(world, false, now, out);
                }
                self.peer_code = Some(code);
                let first_time = self.ready_at.is_none();
                if self.compare_codes(world) || first_time {
                    self.start_exchange(world, now, out);
                }
                if self.in_step { Heard::InStep } else { Heard::Nothing }
            }
            // Сосед уже проверил меня, а его доказательство потерялось. Оно придёт ещё раз.
            _ if self.ready_at.is_none() => Heard::Nothing,
            Frame::Digest { last, cells } => {
                cells.into_iter().for_each(|(key, stamp)| self.learn(key, stamp));
                self.peer_digest_complete |= last;
                Heard::Nothing
            }
            Frame::Records { seq, records } => {
                records.iter().for_each(|record| self.learn(record.key, record.stamp));
                out.extend(self.pack(&Frame::Ack(seq), now));
                Heard::Records(records)
            }
            Frame::Ack(seq) => {
                if let Some(index) = self.flights.iter().position(|flight| flight.seq == seq) {
                    let flight = self.flights.remove(index).expect("номер только что найден");
                    // У повторной отправки номер новый, поэтому чужое подтверждение сюда не попадёт.
                    self.delay.measured(now.saturating_sub(flight.sent_at));
                    flight.cells.into_iter().for_each(|(key, stamp)| self.learn(key, stamp));
                }
                Heard::Nothing
            }
            Frame::Ping { rssi } => {
                if let Some(rssi) = rssi {
                    self.set_rssi(rssi);
                }
                Heard::Nothing
            }
            Frame::Extra(message) if self.in_step && !self.is_wide() => Heard::Extra(message),
            Frame::Extra(_) => Heard::Nothing,
        }
    }

    /// Сообщение не о записях. Дойдёт ли оно, сеть не следит.
    pub fn extra(&mut self, message: Vec<u8>, now: Millis) -> Vec<Vec<u8>> {
        self.pack(&Frame::Extra(message), now)
    }

    /// Мой код сменился.
    pub fn code_changed(&mut self, world: &World, now: Millis, out: &mut Vec<Vec<u8>>) {
        if self.ready_at.is_some() {
            let caught_up = self.compare_codes(world);
            self.ready_at = Some(now);
            self.send_proof(world, false, now, out);
            if caught_up {
                self.start_exchange(world, now, out);
            }
        }
    }

    /// `true`, если коды только что совпали.
    fn compare_codes(&mut self, world: &World) -> bool {
        let was_in_step = self.in_step;
        self.in_step = matches!(
            (self.peer, self.peer_nonce, self.peer_code),
            (Some(peer), Some(nonce), Some(code)) if world.keys().check_link_proof(peer, &nonce, &self.my_nonce, &code)
        );
        self.in_step && !was_in_step
    }

    /// Начинает обмен с чистого листа: записи, закрытые прежним кодом, сосед мог не прочитать.
    fn start_exchange(&mut self, world: &World, now: Millis, out: &mut Vec<Vec<u8>>) {
        self.ready_at = Some(now);
        self.known.clear();
        self.sent_at.clear();
        self.flights.clear();
        self.peer_digest_complete = false;
        self.send_digest(world, now, out);
    }

    fn send_proof(&mut self, world: &World, answer: bool, now: Millis, out: &mut Vec<Vec<u8>>) {
        let Some(nonce) = self.peer_nonce else { return };
        let member = world.network().link_proof(world.me(), &self.my_nonce, &nonce);
        let code = world.keys().link_proof(world.me(), &self.my_nonce, &nonce);
        out.extend(self.pack(&Frame::Proof { member, code, answer }, now));
    }

    /// Поддерживает разговор: знакомится, отправляет новости, а в тишине подаёт голос.
    /// По запасному соединению новости не идут.
    pub fn pump(&mut self, world: &World, spare: bool, now: Millis, out: &mut Vec<Vec<u8>>) {
        self.idle = false;
        let Some(ready_at) = self.ready_at else {
            if now.saturating_sub(self.last_spoke) >= HELLO_EVERY {
                out.extend(self.hello(world.me(), now));
            }
            return;
        };
        if !self.peer_digest_complete && now.saturating_sub(ready_at) < DIGEST_TIMEOUT {
            return;
        }
        if !spare {
            self.send_news(world, now, out);
        }
        if !self.in_step && now.saturating_sub(self.last_spoke) >= PROOF_EVERY {
            self.send_proof(world, true, now, out);
        } else if now.saturating_sub(self.last_spoke) >= PING_EVERY {
            let rssi = self.rssi;
            out.extend(self.pack(&Frame::Ping { rssi }, now));
        }
    }

    /// Отправляет всё свежее, чего у соседа ещё нет, пока есть место в окне.
    fn send_news(&mut self, world: &World, now: Millis, out: &mut Vec<Vec<u8>>) {
        let (patience, before) = (self.delay.patience(), self.flights.len());
        self.flights.retain(|flight| now.saturating_sub(flight.sent_at) < patience);
        if self.flights.len() < before {
            self.delay.missed();
        }
        let window = if self.is_wide() { WIDE_WINDOW } else { WINDOW };
        if self.flights.len() < window {
            let mut queue = self.missing(world, now).into_iter().peekable();
            while self.flights.len() < window && queue.peek().is_some() {
                let batch = self.next_batch(&mut queue);
                self.send_records(batch, now, out);
            }
            self.idle = queue.peek().is_none();
        }
    }

    /// Чего нет у соседа, самое важное впереди.
    fn missing<'w>(&self, world: &'w World, now: Millis) -> Vec<&'w Record> {
        let in_flight: HashSet<(CellKey, Stamp)> =
            self.flights.iter().flat_map(|flight| flight.cells.iter().copied()).collect();
        let mut queue: Vec<_> = world
            .stamps()
            .filter(|(key, stamp)| self.known.get(key).map_or(true, |known| known < stamp))
            .filter(|cell| !in_flight.contains(cell))
            .filter(|(key, _)| Some(key.author) != self.peer && self.may_discuss(key))
            .filter_map(|(key, _)| {
                let priority = priority(world, &key, self.peer, self.is_wide());
                let waited = self.sent_at.get(&key).map_or(Millis::MAX, |sent| now.saturating_sub(*sent));
                (waited >= priority.spacing).then_some((priority, std::cmp::Reverse(waited), key))
            })
            .collect();
        queue.sort_unstable();
        queue.into_iter().filter_map(|(_, _, key)| world.record(&key)).collect()
    }

    /// Набирает записей на один пакет, но не меньше одной.
    fn next_batch<'w>(&self, queue: &mut std::iter::Peekable<impl Iterator<Item = &'w Record>>) -> Vec<Record> {
        const FRAME_OVERHEAD: usize = 4;
        let mut room = self.mtu.saturating_sub(FRAME_OVERHEAD);
        let mut batch = Vec::new();
        while let Some(record) = queue.next_if(|record| batch.is_empty() || record.encoded_len() <= room) {
            room = room.saturating_sub(record.encoded_len());
            batch.push(record.clone());
        }
        batch
    }

    fn send_records(&mut self, records: Vec<Record>, now: Millis, out: &mut Vec<Vec<u8>>) {
        let cells: Vec<_> = records.iter().map(|record| (record.key, record.stamp)).collect();
        cells.iter().for_each(|(key, _)| {
            self.sent_at.insert(*key, now);
        });
        let seq = self.next_seq;
        self.next_seq = self.next_seq.wrapping_add(1);
        self.flights.push_back(Flight { seq, sent_at: now, cells });
        out.extend(self.pack(&Frame::Records { seq, records }, now));
    }

    fn send_digest(&mut self, world: &World, now: Millis, out: &mut Vec<Vec<u8>>) {
        const CELLS_PER_FRAME: usize = 40;
        let cells: Vec<_> = world.stamps().filter(|(key, _)| self.may_discuss(key)).collect();
        let mut parts = cells.chunks(CELLS_PER_FRAME).peekable();
        if parts.peek().is_none() {
            out.extend(self.pack(&Frame::Digest { last: true, cells: Vec::new() }, now));
        }
        while let Some(part) = parts.next() {
            let last = parts.peek().is_none();
            out.extend(self.pack(&Frame::Digest { last, cells: part.to_vec() }, now));
        }
    }

    fn may_discuss(&self, key: &CellKey) -> bool {
        self.in_step || key.kind == CellKind::KeyChange
    }

    fn learn(&mut self, key: CellKey, stamp: Stamp) {
        self.known.entry(key).and_modify(|known| *known = stamp.max(*known)).or_insert(stamp);
    }

    fn pack(&mut self, frame: &Frame, now: Millis) -> Vec<Vec<u8>> {
        self.last_spoke = now;
        let packets = self.splitter.split(&frame.encode(), self.mtu);
        self.sent_bytes += packets.iter().map(|packet| packet.len() as u64).sum::<u64>();
        packets
    }
}

/// Одиночные замеры прыгают на десяток дБ, поэтому сглаживаем.
pub(crate) fn smooth_rssi(old: Option<i8>, new: i8) -> i8 {
    old.map_or(new, |old| ((i16::from(old) * 3 + i16::from(new)) / 4) as i8)
}
