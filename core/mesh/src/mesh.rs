use std::collections::{BTreeMap, BTreeSet, HashMap};

use meshmap_crypto::random_bytes;
use meshmap_proto::{CellKey, PlayerId, Record, Stamp};
use meshmap_state::World;

use crate::peers::Peers;
use crate::session::{Heard, LinkId, LinkKind, LinkQuality, LinkReport, Session};
use crate::Millis;

/// Всего соединений Bluetooth у одного телефона. Соединения с сервером в эти пределы не входят.
const MAX_LINKS: usize = 6;
/// Из них обычных. Остальные берегутся для тех, о ком через сеть ничего не слышно:
/// такое соединение связывает две отдельные группы.
const REGULAR_LINKS: usize = 4;
/// Вместе с запасными и теми, где сосед ещё не назвал себя. Bluetooth в телефоне больше почти не тянет,
/// а в толпе к одному телефону могут прийти сразу многие.
const MAX_SESSIONS: usize = 8;
/// Столько секунд новости о человеке считаются свежими.
const REACHABLE_SECS: u32 = 90;

#[derive(Debug, Clone, PartialEq)]
pub enum Output {
    Connect(PlayerId),
    Disconnect(LinkId),
    Send { link: LinkId, packet: Vec<u8> },
    Received { link: LinkId, records: Vec<Record> },
    /// Сосед по Bluetooth прислал сообщение не о записях.
    Extra { peer: PlayerId, message: Vec<u8> },
    /// Изменился список прямых соединений.
    LinksChanged,
}

#[derive(Default)]
pub struct Mesh {
    sessions: BTreeMap<LinkId, Session>,
    peers: Peers,
    /// Что сервер точно знал, когда связь с ним оборвалась.
    server_knew: HashMap<CellKey, Stamp>,
}

impl Mesh {
    /// Соседи с прямым соединением, каждый один раз.
    pub fn neighbours(&self) -> impl Iterator<Item = (PlayerId, LinkQuality)> + '_ {
        let main = self.main_links();
        self.sessions
            .values()
            .filter(move |session| session.is_in_step() && main.values().any(|link| *link == session.link))
            .filter_map(|session| Some((session.known_peer()?, session.quality())))
    }

    /// Соседи по Bluetooth с тем же кодом. `true`: важного для них сейчас нет, можно слать карту.
    pub fn bluetooth_neighbours(&self) -> Vec<(PlayerId, bool)> {
        let main = self.main_links();
        self.narrow()
            .filter(|session| session.is_in_step())
            .filter_map(|session| Some((session.known_peer()?, session)))
            .filter(|(peer, session)| main[peer] == session.link)
            .map(|(peer, session)| (peer, session.is_idle()))
            .collect()
    }

    pub fn send_extra(&mut self, peer: PlayerId, message: Vec<u8>, now: Millis) -> Vec<Output> {
        let Some(link) = self.main_links().get(&peer).copied() else { return Vec::new() };
        let packets = self.sessions.get_mut(&link).map(|session| session.extra(message, now)).unwrap_or_default();
        sends(link, packets).collect()
    }

    pub fn report(&self, now: Millis) -> Vec<LinkReport> {
        self.sessions.values().map(|session| session.report(now)).collect()
    }

    pub fn peer_seen(&mut self, peer: PlayerId, rssi: Option<i8>, now: Millis) {
        self.peers.seen(peer, rssi, now);
    }

    pub fn connect_failed(&mut self, peer: PlayerId, now: Millis) {
        self.peers.failed(peer, now);
    }

    pub fn link_up(&mut self, link: LinkId, kind: LinkKind, mtu: usize, world: &World, now: Millis) -> Vec<Output> {
        if kind != LinkKind::Server && self.narrow().count() >= MAX_SESSIONS {
            if kind == (LinkKind::Bluetooth { outgoing: true }) {
                self.peers.attempt_failed(now);
            }
            return vec![Output::Disconnect(link)];
        }
        let mut session = Session::new(link, kind, mtu, random_bytes(), now);
        let packets = session.hello(world.me(), now);
        self.sessions.insert(link, session);
        sends(link, packets).collect()
    }

    pub fn link_down(&mut self, link: LinkId, now: Millis) -> Vec<Output> {
        let Some(session) = self.sessions.remove(&link) else { return Vec::new() };
        if session.is_wide() {
            if session.is_in_step() {
                self.server_knew = session.into_known();
            }
            return vec![Output::LinksChanged];
        }
        match session.known_peer() {
            Some(peer) if !self.is_linked(peer) => {
                self.peers.failed(peer, now);
                vec![Output::LinksChanged]
            }
            None if session.kind == (LinkKind::Bluetooth { outgoing: true }) => {
                self.peers.attempt_failed(now);
                Vec::new()
            }
            _ => Vec::new(),
        }
    }

    pub fn link_rssi(&mut self, link: LinkId, rssi: i8) {
        if let Some(session) = self.sessions.get_mut(&link) {
            session.set_rssi(rssi);
        }
    }

    pub fn packet(&mut self, link: LinkId, packet: &[u8], world: &World, now: Millis) -> Vec<Output> {
        let Some(session) = self.sessions.get_mut(&link) else { return Vec::new() };
        let mut replies = Vec::new();
        let heard = session.hear(packet, world, now, &mut replies);
        let mut out: Vec<Output> = sends(link, replies).collect();
        match heard {
            Heard::Nothing => {}
            Heard::Refused => {
                out.push(Output::Disconnect(link));
                out.extend(self.link_down(link, now));
            }
            Heard::Extra(message) => {
                let peer = session.known_peer().expect("сосед с тем же кодом уже представился");
                out.push(Output::Extra { peer, message });
            }
            Heard::Records(records) => out.push(Output::Received { link, records }),
            Heard::InStep => out.extend(self.admit(link)),
        }
        out
    }

    /// Код отряда сменился: соседям надо заново доказать, что он у меня есть.
    pub fn code_changed(&mut self, world: &World, now: Millis) -> Vec<Output> {
        let mut out = vec![Output::LinksChanged];
        for (link, session) in &mut self.sessions {
            let mut packets = Vec::new();
            session.code_changed(world, now, &mut packets);
            out.extend(sends(*link, packets));
        }
        out
    }

    /// Сколько записей сервер получит, когда связь с ним вернётся. Пока связь есть, ничего не ждёт.
    pub fn waiting_for_server(&self, world: &World) -> usize {
        if self.sessions.values().any(|session| session.is_wide() && session.is_in_step()) {
            return 0;
        }
        world.stamps().filter(|(key, stamp)| self.server_knew.get(key).map_or(true, |known| known < stamp)).count()
    }

    /// Рассылает новое всем соседям, закрывает мёртвые соединения и ищет новые.
    pub fn tick(&mut self, world: &World, now: Millis) -> Vec<Output> {
        let mut out = Vec::new();
        let dead: Vec<LinkId> = self.sessions.values().filter(|s| s.is_dead(now)).map(|s| s.link).collect();
        for link in dead {
            out.push(Output::Disconnect(link));
            out.extend(self.link_down(link, now));
        }
        out.extend(self.pump(world, now));
        if let Some(peer) = self.next_peer(world, now) {
            out.push(Output::Connect(peer));
        }
        out
    }

    pub fn pump(&mut self, world: &World, now: Millis) -> Vec<Output> {
        let mut out = Vec::new();
        let main = self.main_links();
        for (link, session) in &mut self.sessions {
            let spare = session.known_peer().is_some_and(|peer| main[&peer] != *link);
            let mut packets = Vec::new();
            session.pump(world, spare, now, &mut packets);
            out.extend(sends(*link, packets));
        }
        out
    }

    fn next_peer(&mut self, world: &World, now: Millis) -> Option<PlayerId> {
        let sessions = &self.sessions;
        let linked = |peer| sessions.values().any(|session| session.known_peer() == Some(peer));
        let taken = self.narrow_peers() + self.narrow().filter(|session| session.known_peer().is_none()).count();
        self.peers.choose(world.me(), now, |peer| {
            !linked(peer) && (taken < REGULAR_LINKS || (taken < MAX_LINKS && !is_reachable(peer, world)))
        })
    }

    /// У соседа тот же код отряда. Решает, оставить ли соединение.
    fn admit(&mut self, link: LinkId) -> Vec<Output> {
        let session = &self.sessions[&link];
        if session.is_wide() {
            return vec![Output::LinksChanged];
        }
        let peer = session.known_peer().expect("вызывается для готового соединения");
        self.peers.connected(peer);
        if self.narrow_peers() > MAX_LINKS {
            self.sessions.remove(&link);
            return vec![Output::Disconnect(link)];
        }
        vec![Output::LinksChanged]
    }

    /// Главное соединение с каждым соседом: по нему идут новости.
    ///
    /// Если телефоны подключились друг к другу одновременно, соединений два. Закрывать второе нельзя:
    /// физический канал у них обычно общий, и вместе со вторым оборвётся первое. Поэтому оно остаётся запасным.
    fn main_links(&self) -> BTreeMap<PlayerId, LinkId> {
        let mut main: BTreeMap<PlayerId, &Session> = BTreeMap::new();
        for session in self.sessions.values() {
            let Some(peer) = session.known_peer() else { continue };
            let best = main.entry(peer).or_insert(session);
            if session.opened_at > best.opened_at {
                *best = session;
            }
        }
        main.into_iter().map(|(peer, session)| (peer, session.link)).collect()
    }

    fn narrow(&self) -> impl Iterator<Item = &Session> {
        self.sessions.values().filter(|session| !session.is_wide())
    }

    /// Сколько разных соседей на связи по Bluetooth.
    fn narrow_peers(&self) -> usize {
        self.narrow().filter_map(Session::known_peer).collect::<BTreeSet<_>>().len()
    }

    fn is_linked(&self, peer: PlayerId) -> bool {
        self.sessions.values().any(|session| session.known_peer() == Some(peer))
    }
}

/// До человека и так доходят новости через других.
fn is_reachable(peer: PlayerId, world: &World) -> bool {
    let newest = world.last_heard(world.me());
    match (world.last_heard(peer), newest) {
        (Some(heard), Some(now)) => now.since(heard) <= REACHABLE_SECS,
        _ => false,
    }
}

fn sends(link: LinkId, packets: Vec<Vec<u8>>) -> impl Iterator<Item = Output> {
    packets.into_iter().map(move |packet| Output::Send { link, packet })
}

#[cfg(test)]
mod tests {
    use meshmap_crypto::{Identity, Invite};
    use meshmap_proto::{Status, Vitals};

    use super::*;

    #[test]
    fn crowd_cannot_take_more_links_than_bluetooth_has() {
        let me = Identity::from_secret(&[1; 32]);
        let world = World::new(&Invite::first([9; 32], me.public_key(), 1_766_600_000, 3_600, "тест".into()), me);
        let mut mesh = Mesh::default();
        let bluetooth = LinkKind::Bluetooth { outgoing: false };
        let mut refused = 0;
        for number in 0..20 {
            let out = mesh.link_up(LinkId(number), bluetooth, 512, &world, 1_000);
            refused += out.iter().filter(|output| matches!(output, Output::Disconnect(_))).count();
        }
        assert_eq!((mesh.sessions.len(), refused), (MAX_SESSIONS, 12));

        mesh.link_down(LinkId(0), 2_000);
        let out = mesh.link_up(LinkId(20), bluetooth, 512, &world, 2_000);
        assert!(matches!(out[..], [Output::Send { .. }, ..]), "место освободилось");
        let out = mesh.link_up(LinkId(21), LinkKind::Server, 16_000, &world, 2_000);
        assert!(matches!(out[..], [Output::Send { .. }, ..]), "серверу место есть всегда");
    }

    /// Последние места берегутся для чужой группы, как бы громко ни было слышно своих.
    #[test]
    fn strong_signal_does_not_take_the_place_of_a_bridge() {
        let (now, stamp) = (20_000, Stamp::from_secs(100));
        let people = [1, 2, 3].map(|secret| Identity::from_secret(&[secret; 32]));
        let invite = Invite::first([9; 32], people[0].public_key(), 1_766_600_000, 3_600, "тест".into());
        let (friend, stranger) = (people[1].id(), people[2].id());
        let [me, known, _] = people;
        let mut world = World::new(&invite, me);
        let status = Status { vitals: Vitals::Alive, since: stamp };
        world.publish_status(status, stamp);
        world.merge(World::new(&invite, known).publish_status(status, stamp), stamp);

        let seen = |links: u32| {
            let mut mesh = Mesh::default();
            for number in 0..links {
                mesh.link_up(LinkId(number), LinkKind::Bluetooth { outgoing: false }, 512, &world, now);
            }
            for at in [now - 10_000, now] {
                mesh.peer_seen(friend, Some(-40), at);
                mesh.peer_seen(stranger, Some(-95), at);
            }
            mesh.next_peer(&world, now)
        };
        assert_eq!(seen(0), Some(friend));
        assert_eq!(seen(REGULAR_LINKS as u32), Some(stranger));
        assert_eq!(seen(MAX_LINKS as u32), None);
    }
}
