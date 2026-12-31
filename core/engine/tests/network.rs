mod support;

use meshmap_engine::{Answer, Engine, Event, MarkerType, Now, PaceType, PaintType, Query, Refusal, Role, TrackSnapshot};

use support::{computer, Net, ALIVE, DEAD, START_MS, WOUNDED};

#[test]
fn news_travels_through_a_chain_of_phones() {
    let mut net = Net::new(&[0.0, 80.0, 160.0, 240.0, 320.0], 100.0, 0);
    net.run(40);
    assert!(net.everyone_sees_everyone());
    net.send(4, Event::SetVitals { vitals: WOUNDED });
    net.run(2);
    assert_eq!(net.seen_by(0, 4).vitals.id, WOUNDED);
    assert_eq!(net.game(0).players.iter().filter(|player| player.link.is_some()).count(), 1);
}

#[test]
fn color_reaches_everyone_and_changes_for_everyone() {
    let mut net = Net::new(&[0.0, 80.0, 160.0], 100.0, 0);
    net.run(30);
    let first = PaintType::Ready { number: (net.game(2).me % 10) as u8 };
    assert_eq!(net.seen_by(0, 2).color, first, "пока цвет не назван, он следует из номера игрока");
    let own = PaintType::Own { rgb: 0x12_34_56 };
    for color in [PaintType::Ready { number: 3 }, own] {
        net.send(2, Event::SetColor { color });
        net.run(3);
        assert!((0..3).all(|phone| net.seen_by(phone, 2).color == color));
    }
    let now = net.now();
    let outcome = net.phones[2].engine.dispatch(Event::SetColor { color: own }, now).unwrap();
    assert!(!outcome.changed && outcome.actions.is_empty(), "тот же цвет заново не рассылается");

    net.send(2, Event::SetCallsign { callsign: "Лис".into() });
    net.run(3);
    let seen = net.seen_by(0, 2);
    assert_eq!((seen.callsign.as_deref(), seen.color), (Some("Лис"), own));
}

#[test]
fn own_button_works_for_the_whole_squad() {
    let mut net = Net::new(&[0.0, 80.0, 160.0], 100.0, 0);
    net.run(30);
    let paint = PaintType::Own { rgb: 0x12_34_56 };
    let button = |id, title: &str| Event::PutButton { id, title: title.into(), sign: 3, paint };
    net.send(2, button(None, " Отдых "));
    net.send(2, Event::SetVitals { vitals: 3 });
    net.run(3);
    let seen = net.seen_by(0, 2);
    assert_eq!((seen.vitals.id, seen.vitals.title.as_str(), seen.vitals.sign, seen.vitals.paint), (3, "Отдых", 3, paint));

    // Второе нажатие на ту же кнопку время не сбрасывает.
    net.send(2, Event::SetVitals { vitals: 3 });
    net.run(3);
    assert_eq!(net.seen_by(0, 2).vitals_since, seen.vitals_since);

    // Переименовать можно и на ходу: состояние началось тогда же.
    net.send(2, button(Some(3), "Сон"));
    net.run(3);
    let renamed = net.seen_by(0, 2);
    assert_eq!((renamed.vitals.title.as_str(), renamed.vitals_since), ("Сон", seen.vitals_since));

    net.send(2, Event::RemoveButton { id: 3 });
    net.run(3);
    assert_eq!(net.seen_by(0, 2).vitals.id, ALIVE);
    assert_eq!(net.phones[2].engine.snapshot(net.now()).unwrap().buttons.len(), 3);

    // Стандартное состояние с новым видом видно остальным таким же.
    net.send(2, button(Some(WOUNDED), "Нужен медик"));
    net.send(2, Event::SetVitals { vitals: WOUNDED });
    net.run(3);
    assert_eq!(net.seen_by(0, 2).vitals.title, "Нужен медик");
    assert_eq!(net.game(0).players.iter().filter(|player| player.vitals.title == "Жив").count(), 2);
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
    let expected = net.game(0).markers[0].expires_at;
    net.phones[1].x = 4_950.0;
    net.run(120);
    assert_eq!(net.game(3).markers.len(), 1);
    net.send(3, Event::ProlongMarker { author: net.game(0).me, slot: 0, by_secs: 600 });
    net.run(5);
    net.phones[1].x = 50.0;
    net.run(120);
    assert_eq!(net.game(0).markers[0].expires_at, expected + 600_000);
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
    net.send(0, Event::SetVitals { vitals: DEAD });
    net.run(10);
    assert_eq!(net.seen_by(2, 0).vitals.id, DEAD);
    assert_eq!(net.seen_by(3, 0).vitals.id, ALIVE);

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
            net.send(0, Event::SetVitals { vitals: WOUNDED });
        }
        net.run(1);
    }
    let snapshot = net.phones[0].engine.snapshot(net.now()).unwrap();
    assert!(snapshot.recording.on && !snapshot.recording.failed && snapshot.tracks.is_empty());
    assert!((snapshot.recording.meters - 390.0).abs() < 5.0);

    net.send(0, Event::LeaveGame);
    net.run(5);
    let track = net.phones[0].engine.snapshot(net.now()).unwrap().tracks.remove(0);
    let Answer::Track(TrackSnapshot { points, .. }) = net.phones[0].engine.answer(Query::Track { track: track.id }, net.now()).unwrap() else {
        panic!("ответ не о треке")
    };
    assert_eq!(points.len(), 40);
    assert_eq!((points[0].vitals, points[39].vitals), (ALIVE, WOUNDED));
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
    let Answer::Track(TrackSnapshot { points, .. }) = net.phones[0].engine.answer(Query::Track { track: 1 }, net.now()).unwrap() else {
        panic!("ответ не о треке")
    };
    assert_eq!(points.len(), 120);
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
    net.send(3, Event::SetVitals { vitals: DEAD });
    net.run(4);
    assert_eq!(net.seen_by(1, 3).vitals.id, DEAD);
    assert_ne!(net.game(3).captain, Some(net.game(computer_index).me));
}

#[test]
fn each_player_shows_which_way_the_news_came() {
    // Первые двое рядом, третий далеко. Второй без сервера.
    let mut net = Net::new(&[0.0, 50.0, 900.0], 100.0, 0);
    let computer_index = net.add_computer();
    net.run(5);
    net.send(0, Event::ConnectServer { code: computer("http://10.0.0.2") });
    net.plug_in(0, computer_index);
    let far = net.plug_in(2, computer_index);
    net.run(20);
    let ways = |net: &Net, phone, player| {
        let seen = net.seen_by(phone, player);
        (seen.by_bluetooth.is_some(), seen.by_server.is_some())
    };
    assert_eq!(ways(&net, 0, 1), (true, false), "сосед рядом");
    assert_eq!(ways(&net, 0, 2), (false, true), "далёкий только через сервер");
    assert_eq!(ways(&net, 1, 2), (true, false), "до второго новости с сервера доходят по Bluetooth");

    // Далёкий замолчал: его последняя новость больше не молодеет.
    let last = net.seen_by(0, 2).by_server;
    net.disconnect(far);
    net.run(200);
    assert_eq!(net.seen_by(0, 2).by_server, last);
    assert!(net.seen_by(0, 1).by_bluetooth > last);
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
    net.send(1, Event::SetVitals { vitals: WOUNDED });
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
            net.send(0, Event::SetVitals { vitals: WOUNDED });
        }
        net.run(1);
    }
    let walker = net.game(0).me;
    for phone in 0..2 {
        let player = net.game(phone).players.into_iter().find(|player| player.id == walker).unwrap();
        let colours: Vec<u16> = player.trail.iter().map(|piece| piece.vitals).collect();
        assert_eq!(colours, [ALIVE, WOUNDED], "телефон {phone}");
    }
}

const USUAL: PaceType = PaceType { every_secs: 30, drift_m: 10, pause_secs: 5 };
const RARE: PaceType = PaceType { every_secs: 120, drift_m: 20, pause_secs: 10 };

#[test]
fn captain_and_server_set_the_pace_and_the_last_word_wins() {
    let mut net = Net::new(&[0.0, 50.0, 100.0], 100.0, 0);
    net.run(20);
    let computer_index = net.add_computer();
    net.plug_in(0, computer_index);
    net.run(10);
    let everyone_has = |net: &Net, pace| (0..4).all(|phone| net.game(phone).pace.rule == pace);
    assert!(everyone_has(&net, USUAL) && net.game(2).pace.set_by.is_none());

    net.send(1, Event::SetPace { pace: RARE });
    net.run(5);
    assert!(everyone_has(&net, USUAL), "рядовой боец частоту не меняет");

    net.send(0, Event::SetPace { pace: RARE });
    net.run(5);
    assert!(everyone_has(&net, RARE));
    let pace = net.game(2).pace;
    assert_eq!((pace.set_by, pace.fresh_ms), (Some(net.game(0).me), 150_000));

    let often = PaceType { every_secs: 15, drift_m: 3, pause_secs: 1 };
    net.send(computer_index, Event::SetPace { pace: often });
    net.run(5);
    assert!(everyone_has(&net, often));
    assert_eq!(net.game(2).pace.set_by, Some(net.game(computer_index).me));

    net.send(0, Event::SetPace { pace: PaceType { every_secs: 0, ..often } });
    net.run(5);
    assert!(everyone_has(&net, often), "такого на экране не выбрать");
}

#[test]
fn absent_player_gets_the_pace_when_he_returns() {
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    net.phones[1].x = 5_000.0;
    net.run(5);
    net.send(0, Event::SetPace { pace: RARE });
    net.run(5);
    assert_eq!(net.game(1).pace.rule, USUAL);
    net.phones[1].x = 50.0;
    net.run(60);
    assert_eq!(net.game(1).pace.rule, RARE);
}

#[test]
fn pace_really_changes_how_often_places_arrive() {
    // Боец стоит, поэтому место уходит только по сроку.
    let arrivals = |pace| {
        let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
        net.run(20);
        net.send(0, Event::SetPace { pace });
        net.run(5);
        let mut places: Vec<_> = (0..600).map(|_| { net.run(1); net.seen_by(0, 1).place_at }).collect();
        places.dedup();
        places.len()
    };
    assert_eq!((arrivals(USUAL), arrivals(RARE)), (21, 6));
}

#[test]
fn pace_outlives_the_player_who_set_it() {
    let mut net = Net::new(&[0.0, 50.0, 100.0], 100.0, 0);
    net.run(20);
    net.send(0, Event::SetPace { pace: RARE });
    net.run(5);
    let old_captain = net.game(0).me;
    net.send(0, Event::LeaveGame);
    net.run(10);
    let captain = (1..3).find(|phone| net.game(*phone).captain == Some(net.game(*phone).me)).unwrap();
    net.send(captain, Event::ChangeCode { remove: Some(old_captain) });
    net.run(10);
    assert!((1..3).all(|phone| net.game(phone).pace.rule == RARE));
}
