//! Симулятор: много телефонов с настоящим ядром и ненадёжным радио между ними.

use std::collections::{HashMap, HashSet, VecDeque};

use meshmap_crypto::Code;
use meshmap_engine::{Action, Answer, Engine, Event, Fix, GameSnapshot, MarkerType, Now, PlayerSnapshot, Query, Refusal, Role, VitalsType};
use meshmap_proto::ServerCard;

const START_MS: u64 = 1_766_600_000_000;
const MTU: usize = 512;
/// Место компьютера: далеко от всех, поэтому по Bluetooth его не слышно.
const COMPUTER: f64 = 1e6;

/// Предсказуемая случайность: ошибка всегда повторяется с тем же зерном.
struct Dice(u64);

impl Dice {
    fn roll(&mut self, percent: u64) -> bool {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        self.0 % 100 < percent
    }
}

struct Phone {
    engine: Engine,
    radio: Option<u32>,
    /// Координата вдоль прямой, метры.
    x: f64,
}

struct Net {
    phones: Vec<Phone>,
    /// Номер соединения -> (кто, у кого, парный номер).
    links: HashMap<u32, (usize, usize, u32)>,
    /// Соединения с сервером: от расстояния не зависят.
    cables: HashSet<u32>,
    air: VecDeque<(usize, u32, String)>,
    next_link: u32,
    range: f64,
    loss_percent: u64,
    clock_ms: u64,
    dice: Dice,
    max_links: usize,
    /// Сколько раз телефоны соединялись.
    opened: usize,
}

impl Net {
    fn new(positions: &[f64], range: f64, loss_percent: u64) -> Self {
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

    fn now(&self) -> Now {
        Now { unix_ms: START_MS + self.clock_ms, steady_ms: 1_000 + self.clock_ms }
    }

    fn game(&self, phone: usize) -> GameSnapshot {
        self.phones[phone].engine.snapshot(self.now()).unwrap().game.unwrap()
    }

    fn send(&mut self, phone: usize, event: Event) {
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

    fn hears(&self, a: usize, b: usize) -> bool {
        a != b
            && self.phones[a].radio.is_some()
            && self.phones[b].radio.is_some()
            && (self.phones[a].x - self.phones[b].x).abs() <= self.range
    }

    fn connect(&mut self, from: usize, peer: u32) {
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
    fn disconnect(&mut self, link: u32) {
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

    fn deliver(&mut self) {
        for _ in 0..self.air.len() {
            let (_, link, data) = self.air.pop_front().unwrap();
            if let Some(&(_, to, twin)) = self.links.get(&link) {
                if !self.dice.roll(self.loss_percent) {
                    self.send(to, Event::Packet { link: twin, data });
                }
            }
        }
    }

    fn step(&mut self) {
        self.clock_ms += 1_000;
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
                    self.send(phone, Event::PeerSeen { peer });
                }
            }
            if self.phones[phone].x == COMPUTER {
                self.send(phone, Event::Tick);
                continue;
            }
            let lat = 60.0 + self.phones[phone].x / 111_195.0;
            let fix = Fix { lat, lon: 30.0, heading: None, speed: 0.0, accuracy: 5.0, gps_time_ms: None };
            self.send(phone, Event::Fix(fix));
            self.send(phone, Event::Tick);
        }
        (0..6).for_each(|_| self.deliver());
        let busiest = (0..self.phones.len())
            .map(|phone| self.links.values().filter(|(owner, ..)| *owner == phone).count())
            .max();
        self.max_links = self.max_links.max(busiest.unwrap_or(0));
    }

    fn run(&mut self, seconds: u32) {
        (0..seconds).for_each(|_| self.step());
    }

    fn everyone_sees_everyone(&self) -> bool {
        (0..self.phones.len()).all(|phone| {
            let players = self.game(phone).players;
            players.len() == self.phones.len() && players.iter().all(|p| p.place.is_some() && p.callsign.is_some())
        })
    }

    fn seen_by(&self, phone: usize, player: usize) -> PlayerSnapshot {
        let id = self.game(player).me;
        self.game(phone).players.into_iter().find(|p| p.id == id).unwrap()
    }
}

#[test]
fn news_travels_through_a_chain_of_phones() {
    let mut net = Net::new(&[0.0, 80.0, 160.0, 240.0, 320.0], 100.0, 0);
    net.run(40);
    assert!(net.everyone_sees_everyone());
    net.send(4, Event::SetVitals { vitals: VitalsType::Wounded });
    net.run(2);
    assert_eq!(net.seen_by(0, 4).vitals, VitalsType::Wounded);
    assert_eq!(net.game(0).players.iter().filter(|player| player.link.is_some()).count(), 1);
}

/// Пока цвет не назван, в сеть уходит запись прежнего вида.
#[test]
fn color_reaches_everyone_and_changes_for_everyone() {
    let mut net = Net::new(&[0.0, 80.0, 160.0], 100.0, 0);
    net.run(30);
    assert_eq!(net.seen_by(0, 2).color, net.game(2).me as u8, "у прежней записи цвет следует из номера игрока");
    for color in [3, 12] {
        net.send(2, Event::SetColor { color });
        net.run(3);
        assert!((0..3).all(|phone| net.seen_by(phone, 2).color == color));
    }
    let now = net.now();
    let outcome = net.phones[2].engine.dispatch(Event::SetColor { color: 12 }, now).unwrap();
    assert!(!outcome.changed && outcome.actions.is_empty(), "тот же цвет заново не рассылается");

    net.send(2, Event::SetCallsign { callsign: "Лис".into() });
    net.run(3);
    let seen = net.seen_by(0, 2);
    assert_eq!((seen.callsign.as_deref(), seen.color), (Some("Лис"), 12));
}

#[test]
fn lossy_radio_still_converges() {
    let positions: Vec<f64> = (0..12).map(|n| f64::from(n) * 40.0).collect();
    let mut net = Net::new(&positions, 100.0, 30);
    net.run(180);
    assert!(net.everyone_sees_everyone());
}

#[test]
fn crowd_does_not_split_into_groups() {
    let positions: Vec<f64> = (0..30).map(f64::from).collect();
    let mut net = Net::new(&positions, 100.0, 5);
    net.run(150);
    assert!(net.everyone_sees_everyone());
    assert!(net.max_links <= 8, "слишком много соединений: {}", net.max_links);
}

#[test]
fn walking_player_carries_news_between_groups() {
    let mut net = Net::new(&[0.0, 50.0, 5_000.0, 5_050.0], 100.0, 0);
    net.run(30);
    let (lat, lon) = (60.0, 30.0);
    net.send(0, Event::PlaceMarker { lat, lon, kind: MarkerType::Mortar, lifetime_secs: 3600 });
    net.run(5);
    assert!(net.game(3).markers.is_empty());
    net.phones[1].x = 4_950.0;
    net.run(120);
    assert_eq!(net.game(3).markers.len(), 1);
    net.send(3, Event::ProlongMarker { author: net.game(0).me, slot: 0, by_secs: 600 });
    net.run(5);
    net.phones[1].x = 50.0;
    net.run(120);
    let marker = &net.game(0).markers[0];
    assert_eq!(marker.expires_at - marker.created_at, 4_200_000);
}

#[test]
fn captain_leaves_and_the_next_one_takes_over() {
    let mut net = Net::new(&[0.0, 10.0, 20.0], 100.0, 0);
    net.run(30);
    let first = net.game(0).me;
    assert!((0..3).all(|phone| net.game(phone).captain == Some(first)));
    net.send(0, Event::LeaveGame);
    net.run(5);
    assert!(net.phones[0].engine.snapshot(net.now()).unwrap().game.is_none());
    assert_eq!(net.phones[0].radio, None);
    let game = net.game(1);
    assert_eq!(game.players.len(), 2);
    assert_ne!(game.captain, Some(first));
    assert_eq!(game.captain, net.game(2).captain);
}

#[test]
fn different_squads_never_meet() {
    let mut net = Net::new(&[0.0, 10.0], 100.0, 0);
    net.send(1, Event::CreateSquad { name: "другой".into(), duration_secs: 3600 });
    net.run(30);
    assert_eq!(net.game(0).players.len(), 1);
    assert_eq!(net.game(1).players.len(), 1);
}

#[test]
fn wrong_and_expired_codes_are_explained() {
    let mut phone = Engine::in_memory(Role::Phone).unwrap();
    let now = Now { unix_ms: START_MS, steady_ms: 0 };
    let mut join = |code: &str| phone.dispatch(Event::JoinSquad { code: code.into() }, now).unwrap().refusal;
    assert_eq!(join("https://example.com"), Some(Refusal::NotAnInvite));
    let mut net = Net::new(&[0.0], 100.0, 0);
    let code = net.game(0).code;
    net.clock_ms += 90_000_000;
    let later = net.now();
    let outcome = phone.dispatch(Event::JoinSquad { code }, later).unwrap();
    assert_eq!(outcome.refusal, Some(Refusal::GameEnded));
}

#[test]
fn broken_link_recovers_and_stays() {
    let mut net = Net::new(&[0.0, 10.0], 50.0, 0);
    net.run(30);
    net.phones[1].x = 500.0;
    net.run(5);
    net.phones[1].x = 10.0;
    net.run(40);

    let opened = net.opened;
    for _ in 0..120 {
        net.run(1);
        assert!((0..2).all(|phone| net.game(phone).players.iter().any(|player| player.link.is_some())), "связь мигает");
    }
    assert_eq!(net.opened, opened, "соединение переоткрывалось");
}

/// Знакомство сорвалось: ждать общего срока попытки незачем.
#[test]
fn interrupted_handshake_is_retried_soon() {
    let mut net = Net::new(&[0.0, 10.0], 50.0, 100);
    while net.opened == 0 {
        net.run(1);
    }
    let link = *net.links.keys().next().unwrap();
    net.disconnect(link);
    net.loss_percent = 0;
    net.run(12);
    assert!(net.game(0).players.iter().any(|player| player.link.is_some()));
}

#[test]
fn removed_player_loses_the_game_and_others_do_not_notice() {
    let mut net = Net::new(&[0.0, 80.0, 160.0, 240.0], 100.0, 10);
    net.run(60);
    let (spy, old_code) = (net.game(3).me, net.game(0).code);
    net.send(1, Event::ChangeCode { remove: Some(spy) });
    net.run(5);
    assert_eq!(net.game(0).code, old_code, "код меняет только капитан");

    net.send(0, Event::ChangeCode { remove: Some(spy) });
    net.run(60);
    let code = net.game(0).code;
    assert_ne!(code, old_code);
    for phone in 0..3 {
        let game = net.game(phone);
        assert_eq!((game.code, game.players.len(), game.locked_out), (code.clone(), 3, false));
        assert!(game.players.iter().any(|player| player.link.is_some()));
    }
    assert!(net.game(3).locked_out);

    // Новости у своих ходят по-прежнему, а к исключённому больше не попадают.
    net.send(0, Event::SetVitals { vitals: VitalsType::Dead });
    net.run(10);
    assert_eq!(net.seen_by(2, 0).vitals, VitalsType::Dead);
    assert_eq!(net.seen_by(3, 0).vitals, VitalsType::Alive);

    // По новому коду можно войти снова, но уже новым игроком.
    net.send(3, Event::JoinSquad { code });
    net.run(60);
    assert_ne!(net.game(3).me, spy);
    assert!(net.everyone_sees_everyone());
}

#[test]
fn absent_player_gets_the_new_code_when_he_returns() {
    let mut net = Net::new(&[0.0, 50.0, 100.0], 100.0, 0);
    net.run(40);
    net.phones[2].x = 5_000.0;
    net.run(10);
    net.send(0, Event::ChangeCode { remove: None });
    net.run(10);
    assert_ne!(net.game(2).code, net.game(0).code);
    net.phones[2].x = 100.0;
    net.run(60);
    assert_eq!(net.game(2).code, net.game(0).code);
    assert!(net.everyone_sees_everyone());
}

#[test]
fn code_change_survives_a_restart() {
    let file = std::env::temp_dir().join(format!("meshmap-code-{}.db", std::process::id()));
    let now = Now { unix_ms: START_MS, steady_ms: 0 };
    let mut phone = Engine::open(&file).unwrap();
    phone.dispatch(Event::SetCallsign { callsign: "Ворон".into() }, now).unwrap();
    phone.dispatch(Event::CreateSquad { name: "тест".into(), duration_secs: 3600 }, now).unwrap();
    let old = phone.snapshot(now).unwrap().game.unwrap().code;
    phone.dispatch(Event::ChangeCode { remove: None }, now).unwrap();
    phone.dispatch(Event::Tick, now).unwrap();
    let game = phone.snapshot(now).unwrap().game.unwrap();
    drop(phone);

    let mut phone = Engine::open(&file).unwrap();
    phone.restore(now).unwrap();
    let restored = phone.snapshot(now).unwrap().game.unwrap();
    assert_ne!(restored.code, old);
    assert_eq!((restored.code, restored.players.len()), (game.code, 1));
    assert_eq!(restored.players[0].callsign.as_deref(), Some("Ворон"));
    drop(phone);
    std::fs::remove_file(file).unwrap();
}

#[test]
fn own_marker_arrives_with_its_picture() {
    let mut net = Net::new(&[0.0, 80.0, 160.0], 100.0, 0);
    net.run(40);
    let place = |image: &str| Event::PlaceOwnMarker {
        lat: 60.0,
        lon: 30.0,
        title: "Склад".into(),
        image: image.into(),
        lifetime_secs: 900,
    };
    let image = "AAEC".repeat(2_000);
    net.send(0, place(&image));
    net.send(0, place(&image));
    net.run(15);
    let markers = net.game(2).markers;
    assert_eq!(markers.len(), 2);
    assert_eq!(markers[0].title.as_deref(), Some("Склад"));
    assert_eq!(markers[0].picture, markers[1].picture);
    let picture = markers[0].picture.clone().expect("рисунок дошёл через соседа");
    let answer = net.phones[2].engine.answer(Query::Picture { picture }, net.now()).unwrap();
    assert_eq!(answer, Answer::Picture(Some(image)));
}

#[test]
fn track_remembers_the_way_and_the_vitals() {
    let mut net = Net::new(&[0.0], 100.0, 0);
    net.send(0, Event::RecordTrack { on: true });
    for step in 0..40 {
        net.phones[0].x = f64::from(step) * 10.0;
        if step == 20 {
            net.send(0, Event::SetVitals { vitals: VitalsType::Wounded });
        }
        net.run(1);
    }
    let snapshot = net.phones[0].engine.snapshot(net.now()).unwrap();
    assert!(snapshot.recording.on && !snapshot.recording.failed && snapshot.tracks.is_empty());
    assert!((snapshot.recording.meters - 390.0).abs() < 5.0);

    net.send(0, Event::LeaveGame);
    net.run(5);
    let track = net.phones[0].engine.snapshot(net.now()).unwrap().tracks.remove(0);
    let Answer::Track(points) = net.phones[0].engine.answer(Query::Track { track: track.id }, net.now()).unwrap() else {
        panic!("ответ не о треке")
    };
    assert_eq!(points.len(), 40);
    assert_eq!((points[0].vitals, points[39].vitals), (VitalsType::Alive, VitalsType::Wounded));
    net.send(0, Event::DeleteTrack { track: track.id });
    assert!(net.phones[0].engine.snapshot(net.now()).unwrap().tracks.is_empty());
}

#[test]
fn track_being_recorded_is_not_deleted() {
    let mut net = Net::new(&[0.0], 100.0, 0);
    net.send(0, Event::RecordTrack { on: true });
    for step in 0..120 {
        net.phones[0].x = f64::from(step) * 10.0;
        if step == 80 {
            net.send(0, Event::DeleteTrack { track: 1 });
        }
        net.run(1);
    }
    assert!(!net.phones[0].engine.snapshot(net.now()).unwrap().recording.failed);

    net.send(0, Event::LeaveGame);
    net.run(5);
    let tracks = net.phones[0].engine.snapshot(net.now()).unwrap().tracks;
    assert_eq!(tracks.iter().map(|track| track.id).collect::<Vec<_>>(), [1]);
    let Answer::Track(points) = net.phones[0].engine.answer(Query::Track { track: 1 }, net.now()).unwrap() else {
        panic!("ответ не о треке")
    };
    assert_eq!(points.len(), 120);
}

/// Код, который показывает компьютер без отряда.
fn computer(address: &str) -> String {
    let server = ServerCard { key: [3; 32], name: "Штаб".into(), addresses: vec![address.into()] };
    Code { invite: None, server: Some(server) }.encode()
}

impl Net {
    /// Ставит компьютер последним, далеко от всех: телефонам он доступен только через сервер.
    fn add_computer(&mut self) -> usize {
        let code = self.game(0).code;
        self.phones.push(Phone { engine: Engine::in_memory(Role::Server).unwrap(), radio: None, x: COMPUTER });
        let index = self.phones.len() - 1;
        self.send(index, Event::SetCallsign { callsign: "Штаб".into() });
        self.send(index, Event::JoinSquad { code });
        self.send(index, Event::AnnounceServer { code: computer("http://10.0.0.2") });
        self.phones[index].radio = None;
        index
    }

    fn plug_in(&mut self, phone: usize, computer: usize) -> u32 {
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

#[test]
fn server_joins_groups_that_cannot_hear_each_other() {
    let mut net = Net::new(&[0.0, 50.0, 5_000.0, 5_050.0], 100.0, 0);
    net.run(30);
    let computer_index = net.add_computer();
    net.send(0, Event::ConnectServer { code: computer("http://10.0.0.2") });
    net.run(5);
    assert_eq!(net.game(1).server.unwrap().shared_by, Some(net.game(0).me), "соседу сервер раздали по Bluetooth");
    assert!(net.game(1).code.contains('~'), "новичок получит сервер вместе с кодом");
    net.plug_in(0, computer_index);
    net.plug_in(2, computer_index);
    net.run(20);

    let people = |net: &Net, phone: usize| net.game(phone).players.iter().filter(|player| player.place.is_some()).count();
    assert!((0..5).all(|phone| people(&net, phone) == 4), "все видят всех, у компьютера места нет");
    net.send(3, Event::SetVitals { vitals: VitalsType::Dead });
    net.run(4);
    assert_eq!(net.seen_by(1, 3).vitals, VitalsType::Dead);
    assert_ne!(net.game(3).captain, Some(net.game(computer_index).me));
}

#[test]
fn new_server_address_reaches_the_squad_by_itself() {
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    let computer_index = net.add_computer();
    net.send(0, Event::ConnectServer { code: computer("http://10.0.0.2") });
    let cable = net.plug_in(0, computer_index);
    net.run(10);
    net.send(computer_index, Event::AnnounceServer { code: computer("https://new.example") });
    net.run(10);
    assert_eq!(net.game(1).server.unwrap().card.addresses, ["https://new.example"]);

    assert_eq!(net.game(0).server.unwrap().waiting, 0);
    net.disconnect(cable);
    net.send(1, Event::SetVitals { vitals: VitalsType::Wounded });
    net.run(3);
    assert!(net.game(0).server.unwrap().waiting > 0, "запись ждёт, пока сервер вернётся");
}

#[test]
fn trail_keeps_the_colour_of_the_steps_already_made() {
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    net.send(1, Event::WatchTrails { on: true });
    for step in 0..60 {
        net.phones[0].x = f64::from(step) * 1.5;
        if step == 30 {
            net.send(0, Event::SetVitals { vitals: VitalsType::Wounded });
        }
        net.run(1);
    }
    let walker = net.game(0).me;
    for phone in 0..2 {
        let player = net.game(phone).players.into_iter().find(|player| player.id == walker).unwrap();
        let colours: Vec<VitalsType> = player.trail.iter().map(|piece| piece.vitals).collect();
        assert_eq!(colours, [VitalsType::Alive, VitalsType::Wounded], "телефон {phone}");
    }
}
