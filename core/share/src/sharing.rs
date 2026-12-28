use std::collections::{HashMap, VecDeque};
use std::fs::File;
use std::path::Path;

use meshmap_crypto::{Identity, MapHash, MapKeys, MapTag};
use meshmap_mesh::Millis;
use meshmap_proto::{PlayerId, Stamp};

use crate::file::{hash, part_count, part_len, Download, Source};
use crate::offer::{tidy_name, MapOffer, Placement, SignedOffer, MAX_BYTES};
use crate::transfer::{Asks, Route};
use crate::wire::{Message, MAX_WINDOW};

/// Кто ещё не видел предложение, получит его в течение этого времени.
const OFFER_LIFE_SECS: u32 = 15 * 60;
/// Часы телефонов немного расходятся.
const MAX_CLOCK_SKEW_SECS: u32 = 120;
const OFFER_EVERY: Millis = 5_000;
/// Версия 0.2.0 на предложение не отвечает, долбить её незачем.
const OFFER_TRIES: u8 = 5;
/// Столько без единой новой части: автора рядом нет.
const STALLED_AFTER: Millis = 3 * 60_000;
const MAX_OFFERS: usize = 16;

/// Текущее время по двум часам.
#[derive(Debug, Clone, Copy)]
pub struct Moment {
    /// По этим часам считаются паузы.
    pub steady: Millis,
    /// Время отряда.
    pub stamp: Stamp,
}

/// Сосед по Bluetooth с тем же кодом отряда.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Neighbour {
    pub id: PlayerId,
    /// Важного для него сейчас нет, канал можно занять картой.
    pub idle: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShareError {
    TooBig,
    Unreadable,
}

/// Что с чужим предложением на этом телефоне.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Stage {
    Offered,
    /// Доля готового, от 0 до 1.
    Loading(f64),
    /// Файл целый, отпечаток сверен.
    Done,
    Failed(f64),
}

enum State {
    /// Карту раздаю я.
    Mine(Source),
    Offered,
    Declined,
    Loading(Download),
    Done(Download),
    /// Недокачанное остаётся: если согласиться снова, загрузка продолжится.
    Failed(Option<Download>),
}

/// Что известно о соседе и этой карте.
#[derive(Default, Clone, Copy)]
struct Contact {
    /// Сосед о карте знает.
    knows: bool,
    /// Узнал о ней раньше меня, значит, ближе к автору. Первый такой лучше остальных.
    source: Option<u8>,
    tries: u8,
    tried_at: Millis,
    /// Сколько раз подряд не прислал часть.
    misses: u32,
}

struct Item {
    signed: SignedOffer,
    state: State,
    heard_at: Millis,
    /// Когда загрузка последний раз сдвинулась.
    moved_at: Millis,
    contacts: HashMap<PlayerId, Contact>,
    asks: Asks,
}

/// Сообщение ждёт, пока соседу нечего отправить важнее.
struct Waiting {
    part: Option<(MapTag, u32)>,
    message: Vec<u8>,
}

pub struct Sharing {
    me: Identity,
    items: Vec<Item>,
    routes: HashMap<PlayerId, Route>,
    queues: HashMap<PlayerId, VecDeque<Waiting>>,
    changed: bool,
    progressed: bool,
}

impl Sharing {
    pub fn new(me: Identity) -> Self {
        Self {
            me,
            items: Vec::new(),
            routes: HashMap::new(),
            queues: HashMap::new(),
            changed: false,
            progressed: false,
        }
    }

    // --- Просьбы игрока

    pub fn share(
        &mut self,
        path: &Path,
        name: &str,
        place: Option<Placement>,
        opacity: f64,
        now: Moment,
    ) -> Result<(), ShareError> {
        let file = File::open(path).map_err(|_| ShareError::Unreadable)?;
        let length = file.metadata().map_err(|_| ShareError::Unreadable)?.len();
        if length > MAX_BYTES {
            return Err(ShareError::TooBig);
        }
        let map = hash(&file).map_err(|_| ShareError::Unreadable)?;
        let known = self.items.iter().position(|item| item.signed.offer.map == map);
        // Повторное предложение должно выглядеть новее прежнего, даже если часы его автора спешили.
        let created = known.map_or(now.stamp, |at| now.stamp.max(self.items[at].signed.offer.created.next()));
        let (author, bytes, name) = (self.me.id(), length as u32, tidy_name(name));
        let offer = MapOffer { map, bytes, author, created, place, opacity: opacity.clamp(0.0, 1.0), name };
        if !offer.is_sane() {
            return Err(ShareError::Unreadable);
        }
        if let Some(at) = known {
            self.items.remove(at);
        }
        self.make_room(true, now);
        let signed = SignedOffer::new(offer, &self.me);
        self.items.push(Item::new(signed, State::Mine(Source::new(file, bytes)), now.steady));
        self.changed = true;
        Ok(())
    }

    pub fn accept(&mut self, map: &MapHash, into: &Path, now: Moment) {
        if let Some(item) = self.items.iter_mut().find(|item| item.signed.offer.map == *map) {
            item.accept(into);
            item.moved_at = now.steady;
            self.changed = true;
        }
    }

    /// Предложение остаётся в памяти: так оно не всплывёт снова, а части для других идут через этот телефон.
    pub fn decline(&mut self, map: &MapHash) {
        let item = self.items.iter_mut().find(|item| item.signed.offer.map == *map);
        if let Some(item) = item.filter(|item| !matches!(item.state, State::Mine(_))) {
            item.state = State::Declined;
            item.asks.drop_mine();
            self.changed = true;
        }
    }

    // --- Что показать

    /// Чужие предложения, кроме отклонённых.
    pub fn offers(&self) -> impl Iterator<Item = (&MapOffer, Stage)> {
        self.items.iter().filter_map(|item| {
            let stage = match &item.state {
                State::Mine(_) | State::Declined => return None,
                State::Offered => Stage::Offered,
                State::Loading(download) => Stage::Loading(download.progress()),
                State::Done(_) => Stage::Done,
                State::Failed(download) => Stage::Failed(download.as_ref().map_or(0.0, Download::progress)),
            };
            Some((&item.signed.offer, stage))
        })
    }

    /// Изменилось то, что игрок должен увидеть сразу.
    pub fn take_changed(&mut self) -> bool {
        std::mem::take(&mut self.changed)
    }

    /// Загрузка продвинулась. Части идут часто, поэтому спрашивать об этом стоит раз в секунду.
    pub fn take_progress(&mut self) -> bool {
        std::mem::take(&mut self.progressed)
    }

    // --- Соседи

    /// Сообщение от соседа. `public_key`: ключ игрока, если он уже известен.
    pub fn hear(
        &mut self,
        from: PlayerId,
        message: &[u8],
        keys: &MapKeys,
        public_key: impl Fn(PlayerId) -> Option<[u8; 32]>,
        now: Moment,
    ) {
        match Message::decode(message) {
            Ok(Message::Offer(sealed)) => {
                if let Some(signed) = SignedOffer::open(&sealed, keys, public_key) {
                    self.hear_offer(from, signed, keys, now);
                }
            }
            Ok(Message::Heard { tag, created }) => {
                if let Some(item) = self.find(&tag, keys).filter(|item| item.signed.offer.created == created) {
                    item.contacts.entry(from).or_default().knows = true;
                }
            }
            Ok(Message::Ask { tag, parts }) => self.hear_ask(from, tag, &parts, keys, now),
            Ok(Message::Part { tag, part, sealed }) => self.hear_part(from, tag, part, sealed, keys, now),
            Err(_) => {}
        }
    }

    /// Что отправить соседям прямо сейчас. `neighbours`: все, с кем есть соединение.
    pub fn pump(&mut self, neighbours: &[Neighbour], keys: &MapKeys, now: Moment) -> Vec<(PlayerId, Vec<u8>)> {
        let linked = |peer: PlayerId| neighbours.iter().any(|neighbour| neighbour.id == peer);
        self.routes.retain(|peer, _| linked(*peer));
        self.queues.retain(|peer, _| linked(*peer));
        let mut out = Vec::new();
        let mut silent = Vec::new();
        for item in &mut self.items {
            item.contacts.retain(|peer, _| linked(*peer));
            let routes = &self.routes;
            let patience = |peer| routes.get(&peer).copied().unwrap_or_default().patience();
            for peer in item.asks.expire(linked, patience, now.steady) {
                item.contacts.entry(peer).or_default().misses += 1;
                silent.push(peer);
            }
            if matches!(item.state, State::Loading(_)) && now.steady.saturating_sub(item.moved_at) >= STALLED_AFTER {
                item.fail();
                self.changed = true;
            }
            out.extend(item.tell(neighbours, keys, now));
        }
        silent.sort_unstable();
        silent.dedup();
        silent.into_iter().for_each(|peer| self.routes.entry(peer).or_default().missed());
        self.ask(neighbours, keys, now, &mut out);
        for neighbour in neighbours.iter().filter(|neighbour| neighbour.idle) {
            let queue = self.queues.remove(&neighbour.id).unwrap_or_default();
            out.extend(queue.into_iter().map(|waiting| (neighbour.id, waiting.message)));
        }
        out
    }

    /// Просит части у соседей, не больше окна у каждого.
    fn ask(&mut self, neighbours: &[Neighbour], keys: &MapKeys, now: Moment, out: &mut Vec<(PlayerId, Vec<u8>)>) {
        let mut room: HashMap<PlayerId, usize> = HashMap::new();
        for Neighbour { id, idle } in neighbours {
            let asked = |item: &Item| item.asks.iter().filter(|ask| ask.sent.is_some_and(|(peer, _)| peer == *id)).count();
            let window = self.routes.entry(*id).or_default().window();
            room.insert(*id, if *idle { window.saturating_sub(self.items.iter().map(asked).sum()) } else { 0 });
        }
        for item in &mut self.items {
            if let (State::Loading(download), Some(best)) = (&item.state, item.route(neighbours, |_| false)) {
                item.asks.want(download.missing(), self.routes[&best].window());
            }
            let mut asks = std::mem::take(&mut item.asks);
            let mut parts: HashMap<PlayerId, Vec<u32>> = HashMap::new();
            for ask in asks.iter_mut().filter(|ask| ask.sent.is_none()) {
                let Some(peer) = item.route(neighbours, |peer| ask.is_for(peer)) else { continue };
                let room = room.get_mut(&peer).expect("дорога идёт только через соседа");
                if *room > 0 {
                    *room -= 1;
                    ask.sent = Some((peer, now.steady));
                    parts.entry(peer).or_default().push(ask.part);
                }
            }
            item.asks = asks;
            let tag = keys.tag(&item.signed.offer.map);
            out.extend(parts.into_iter().map(|(peer, parts)| (peer, Message::Ask { tag, parts }.encode())));
        }
    }

    fn hear_offer(&mut self, from: PlayerId, signed: SignedOffer, keys: &MapKeys, now: Moment) {
        let MapOffer { map, bytes, author, created, .. } = signed.offer;
        if created > now.stamp.plus(MAX_CLOCK_SKEW_SECS) {
            return;
        }
        let known = self.items.iter().position(|item| item.signed.offer.map == map);
        // Сам я об этой карте уже забыл, например после перезапуска. Себе её предлагать незачем.
        let outdated = now.stamp.since(created) >= OFFER_LIFE_SECS || (known.is_none() && author == self.me.id());
        match known {
            Some(at) => {
                let item = &mut self.items[at];
                let offer = &item.signed.offer;
                if created > offer.created && bytes == offer.bytes && !matches!(item.state, State::Mine(_)) && !outdated {
                    item.signed = signed;
                    item.heard_at = now.steady;
                    item.contacts.clear();
                    self.changed = true;
                }
                item.heard_from(from);
            }
            None if outdated => {}
            None if self.make_room(false, now) => {
                let mut item = Item::new(signed, State::Offered, now.steady);
                item.heard_from(from);
                self.items.push(item);
                self.changed = true;
            }
            None => return,
        }
        let message = Message::Heard { tag: keys.tag(&map), created }.encode();
        self.queues.entry(from).or_default().push_back(Waiting { part: None, message });
    }

    fn hear_ask(&mut self, from: PlayerId, tag: MapTag, parts: &[u32], keys: &MapKeys, now: Moment) {
        let queue = self.queues.entry(from).or_default();
        let Some(item) = self.items.iter_mut().find(|item| keys.tag(&item.signed.offer.map) == tag) else { return };
        let MapOffer { map, bytes, .. } = item.signed.offer;
        for part in parts.iter().copied().filter(|part| *part < part_count(bytes)) {
            if queue.len() >= MAX_WINDOW || queue.iter().any(|waiting| waiting.part == Some((tag, part))) {
                continue;
            }
            match item.part(part) {
                Some(data) => {
                    let sealed = keys.seal(&data, &part_context(&map, part));
                    let message = Message::Part { tag, part, sealed }.encode();
                    queue.push_back(Waiting { part: Some((tag, part)), message });
                }
                None if !matches!(item.state, State::Mine(_)) => item.asks.relay(part, from, now.steady),
                None => {}
            }
        }
    }

    fn hear_part(&mut self, from: PlayerId, tag: MapTag, part: u32, sealed: Vec<u8>, keys: &MapKeys, now: Moment) {
        let Some(item) = self.items.iter_mut().find(|item| keys.tag(&item.signed.offer.map) == tag) else { return };
        let MapOffer { map, bytes, author, .. } = item.signed.offer;
        let Some(data) = keys.open(&sealed, &part_context(&map, part)) else { return };
        if part >= part_count(bytes) || data.len() != part_len(part, bytes) {
            return;
        }
        let route = self.routes.entry(from).or_default();
        // Дальше двух соединений длину дороги не узнать, а запас нужен небольшой.
        let hops = if from == author { 1 } else { 2 };
        let Some(ask) = item.asks.answered(part, from, hops, route, now.steady) else { return };
        item.contacts.entry(from).or_default().misses = 0;
        if ask.mine {
            item.moved_at = now.steady;
            self.progressed = true;
            self.changed |= item.keep(part, &data);
        }
        // Ключ у отряда один, поэтому часть уходит дальше такой же, какой пришла.
        let message = Message::Part { tag, part, sealed }.encode();
        for peer in ask.into_waiters() {
            let queue = self.queues.entry(peer).or_default();
            if queue.len() < MAX_WINDOW {
                queue.push_back(Waiting { part: Some((tag, part)), message: message.clone() });
            }
        }
    }

    fn find(&mut self, tag: &MapTag, keys: &MapKeys) -> Option<&mut Item> {
        self.items.iter_mut().find(|item| keys.tag(&item.signed.offer.map) == *tag)
    }

    /// Освобождает место под новое предложение. `mine`: своё важнее чужих, на которые не ответили.
    fn make_room(&mut self, mine: bool, now: Moment) -> bool {
        if self.items.len() < MAX_OFFERS {
            return true;
        }
        let oldest = self
            .items
            .iter()
            .enumerate()
            .filter(|(_, item)| !matches!(item.state, State::Loading(_) | State::Done(_)))
            .filter(|(_, item)| mine || !item.is_fresh(now))
            .min_by_key(|(_, item)| item.heard_at)
            .map(|(at, _)| at);
        oldest.map(|at| self.items.remove(at)).is_some()
    }
}

impl Item {
    fn new(signed: SignedOffer, state: State, now: Millis) -> Self {
        Self { signed, state, heard_at: now, moved_at: now, contacts: HashMap::new(), asks: Asks::default() }
    }

    /// Предложение ещё можно передавать тем, кто его не видел.
    fn is_fresh(&self, now: Moment) -> bool {
        now.stamp.since(self.signed.offer.created) < OFFER_LIFE_SECS
            && now.steady.saturating_sub(self.heard_at) < Millis::from(OFFER_LIFE_SECS) * 1_000
    }

    /// Рассказывает о карте тем, кто о ней ещё не знает.
    fn tell(&mut self, neighbours: &[Neighbour], keys: &MapKeys, now: Moment) -> Vec<(PlayerId, Vec<u8>)> {
        if !self.is_fresh(now) {
            return Vec::new();
        }
        let mut out = Vec::new();
        for peer in neighbours.iter().filter(|neighbour| neighbour.idle).map(|neighbour| neighbour.id) {
            let contact = self.contacts.entry(peer).or_default();
            let waited = contact.tries == 0 || now.steady.saturating_sub(contact.tried_at) >= OFFER_EVERY;
            if peer != self.signed.offer.author && !contact.knows && contact.tries < OFFER_TRIES && waited {
                contact.tries += 1;
                contact.tried_at = now.steady;
                out.push((peer, Message::Offer(self.signed.seal(keys)).encode()));
            }
        }
        out
    }

    fn heard_from(&mut self, peer: PlayerId) {
        let first = self.contacts.values().all(|contact| contact.source.is_none());
        let contact = self.contacts.entry(peer).or_default();
        contact.knows = true;
        contact.source = contact.source.or(Some(u8::from(!first)));
    }

    /// У кого просить части. Кто не отвечал, уходит в конец, поэтому обрыв по дороге обходится сам.
    fn route(&self, neighbours: &[Neighbour], except: impl Fn(PlayerId) -> bool) -> Option<PlayerId> {
        neighbours.iter().map(|neighbour| neighbour.id).filter(|peer| !except(*peer)).min_by_key(|peer| {
            let contact = self.contacts.get(peer).copied().unwrap_or_default();
            let far = *peer != self.signed.offer.author;
            (contact.misses, far, contact.source.unwrap_or(u8::MAX), !contact.knows, *peer)
        })
    }

    fn part(&self, part: u32) -> Option<Vec<u8>> {
        match &self.state {
            State::Mine(source) => source.part(part),
            State::Loading(download) | State::Done(download) | State::Failed(Some(download)) => download.part(part),
            State::Offered | State::Declined | State::Failed(None) => None,
        }
    }

    fn accept(&mut self, into: &Path) {
        self.state = match std::mem::replace(&mut self.state, State::Declined) {
            state @ (State::Mine(_) | State::Done(_)) => state,
            State::Loading(download) | State::Failed(Some(download)) if download.path() == into => {
                State::Loading(download)
            }
            old => {
                // Прежний файл удаляется до того, как появится новый: путь может быть тем же.
                drop(old);
                Download::create(into, self.signed.offer.bytes).map_or(State::Failed(None), State::Loading)
            }
        };
    }

    /// Сохраняет часть. `true`: загрузка кончилась, удачно или нет.
    fn keep(&mut self, part: u32, data: &[u8]) -> bool {
        let State::Loading(download) = &mut self.state else { return false };
        let written = download.write(part, data);
        if written.is_ok() && !download.is_full() {
            return false;
        }
        if written.is_ok() && matches!(download.finish(&self.signed.offer.map), Ok(true)) {
            if let State::Loading(download) = std::mem::replace(&mut self.state, State::Declined) {
                self.state = State::Done(download);
            }
        } else {
            self.fail();
        }
        true
    }

    fn fail(&mut self) {
        self.asks.drop_mine();
        self.state = match std::mem::replace(&mut self.state, State::Declined) {
            State::Loading(download) => State::Failed(Some(download)),
            other => other,
        };
    }
}

/// Привязывает часть к её карте и месту в файле.
fn part_context(map: &MapHash, part: u32) -> Vec<u8> {
    [&b"meshmap/map-part"[..], map, &part.to_be_bytes()].concat()
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;

    use meshmap_crypto::SquadKeys;

    use super::*;

    /// Два телефона рядом. Сообщения доходят сразу.
    struct Pair {
        author: Sharing,
        friend: Sharing,
        keys: SquadKeys,
        folder: PathBuf,
        now: Moment,
    }

    impl Pair {
        fn new(name: &str) -> Self {
            let folder = std::env::temp_dir().join(format!("meshmap-share-{name}-{}", std::process::id()));
            std::fs::create_dir_all(&folder).unwrap();
            Self {
                author: Sharing::new(Identity::from_secret(&[1; 32])),
                friend: Sharing::new(Identity::from_secret(&[2; 32])),
                keys: SquadKeys::derive(&[5; 32]),
                folder,
                now: Moment { steady: 1_000, stamp: Stamp::from_secs(1) },
            }
        }

        fn share(&mut self, name: &str, data: &[u8]) {
            let path = self.folder.join(name);
            std::fs::write(&path, data).unwrap();
            self.author.share(&path, name, None, 1.0, self.now).unwrap();
        }

        /// `spoil` может подменить части по дороге: ключ отряда есть и у того, кто пересылает.
        fn talk(&mut self, spoil: impl Fn(&MapKeys, Message) -> Message) {
            let (author, friend) = (self.author.me.id(), self.friend.me.id());
            let public_key = self.author.me.public_key();
            let known = |player| (player == author).then_some(public_key);
            let keys = self.keys.maps();
            for _ in 0..200 {
                self.now.steady += 50;
                for (_, message) in self.author.pump(&[Neighbour { id: friend, idle: true }], keys, self.now) {
                    let message = spoil(keys, Message::decode(&message).unwrap()).encode();
                    self.friend.hear(author, &message, keys, known, self.now);
                }
                for (_, message) in self.friend.pump(&[Neighbour { id: author, idle: true }], keys, self.now) {
                    self.author.hear(friend, &message, keys, known, self.now);
                }
            }
        }

        fn stage(&self) -> Stage {
            self.friend.offers().next().expect("предложение дошло").1
        }
    }

    impl Drop for Pair {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.folder);
        }
    }

    fn honest(_: &MapKeys, message: Message) -> Message {
        message
    }

    #[test]
    fn map_replaced_by_a_squad_member_is_not_accepted() {
        let mut pair = Pair::new("liar");
        let data = vec![7; 9_000];
        pair.share("a.kml", &data);
        pair.talk(honest);
        let map = pair.friend.offers().next().unwrap().0.map;
        let into = pair.folder.join("into");
        pair.friend.accept(&map, &into, pair.now);
        pair.talk(|keys, message| match message {
            Message::Part { tag, part: 2, .. } => {
                Message::Part { tag, part: 2, sealed: keys.seal(&[8; 2_000], &part_context(&map, 2)) }
            }
            // Часть с другого места файла.
            Message::Part { tag, part: 3, sealed } => Message::Part { tag, part: 4, sealed },
            other => other,
        });
        assert!(matches!(pair.stage(), Stage::Loading(progress) if progress < 1.0), "{:?}", pair.stage());
        pair.talk(|keys, message| match message {
            Message::Part { tag, part: 3, .. } => {
                Message::Part { tag, part: 3, sealed: keys.seal(&[8; 2_000], &part_context(&map, 3)) }
            }
            other => other,
        });
        pair.now.steady += 20_000;
        pair.talk(honest);
        assert_eq!(pair.stage(), Stage::Failed(0.0), "отпечаток не сошёлся");

        pair.friend.accept(&map, &into, pair.now);
        pair.talk(honest);
        assert_eq!(pair.stage(), Stage::Done);
        assert_eq!(std::fs::read(&into).unwrap(), data);
    }

    #[test]
    fn number_of_offers_is_limited() {
        let mut pair = Pair::new("many");
        for number in 0..=MAX_OFFERS {
            pair.share(&format!("{number}.kml"), &[number as u8; 10]);
            pair.talk(honest);
        }
        assert_eq!(pair.author.items.len(), MAX_OFFERS, "самое старое своё ушло");
        assert_eq!(pair.friend.items.len(), MAX_OFFERS, "лишнее чужое не принято");
    }

    #[test]
    fn offer_that_nobody_confirms_is_not_repeated_forever() {
        let mut pair = Pair::new("deaf");
        pair.share("a.kml", b"map");
        let friend = Neighbour { id: pair.friend.me.id(), idle: true };
        let mut sent = 0;
        for _ in 0..200 {
            pair.now.steady += 1_000;
            sent += pair.author.pump(&[friend], pair.keys.maps(), pair.now).len();
        }
        assert_eq!(sent, usize::from(OFFER_TRIES));
        let busy = Neighbour { idle: false, ..friend };
        assert!(pair.author.pump(&[], pair.keys.maps(), pair.now).is_empty());
        assert!(pair.author.pump(&[busy], pair.keys.maps(), pair.now).is_empty(), "сначала важное");
    }
}
