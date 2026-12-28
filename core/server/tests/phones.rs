//! Телефоны и сервер разговаривают через настоящий WebSocket.

mod support;

use std::io::Write;
use std::time::Duration;

use flate2::write::GzEncoder;
use flate2::Compression;
use meshmap_crypto::Code;
use meshmap_engine::Event;
use meshmap_server::seal::Seal;
use reqwest::{Client, StatusCode};
use sha2::{Digest, Sha256};
use support::phone::{exchange, open_file, pair, Phone};
use support::{until, Server};

const MOMENT: Duration = Duration::from_millis(400);
/// Сервер копит новости и рассылает их раз в секунду.
const WHILE: Duration = Duration::from_millis(1500);

#[tokio::test(flavor = "multi_thread")]
async fn two_phones_see_each_other_through_the_server() {
    let server = Server::with_squad().await;
    let (mut raven, mut doc) = (server.phone("Ворон").await, server.phone("Док").await);
    raven.walk(61.52, 30.20, Some(90.0));
    raven.event(Event::SetVitals { vitals: 1 });
    raven.talk(MOMENT).await;
    doc.talk(WHILE).await;

    let seen = doc.game().players.into_iter().find(|player| player.callsign.as_deref() == Some("Ворон")).expect("Док видит Ворона");
    let place = seen.place.unwrap();
    assert!((place.lat - 61.52).abs() < 1e-4 && (place.lon - 30.20).abs() < 1e-4);
    assert_eq!(seen.vitals.id, 1);

    // Сервер сказал, кто подключён, и отозвался на проверку связи.
    let (raven_id, doc_id) = (raven.game().me, doc.game().me);
    let connected: Vec<u64> = doc.letters["status"]["phones"].as_array().unwrap().iter().filter_map(|id| id.as_u64()).collect();
    assert!(connected.contains(&raven_id.into()) && connected.contains(&doc_id.into()));
    doc.ping(5).await;
    doc.talk(MOMENT).await;
    assert_eq!(doc.pong, Some(5));

    // Ворон ушёл, список обновился сам.
    raven.disconnect();
    doc.talk(WHILE).await;
    assert_eq!(doc.letters["status"]["phones"], serde_json::json!([doc_id]));
}

#[tokio::test(flavor = "multi_thread")]
async fn one_phone_is_enough_to_see_its_bluetooth_neighbours() {
    let server = Server::with_squad().await;
    let mut near = server.phone("Бор").await;
    let mut far = Phone::new("Лис");
    far.event(Event::JoinSquad { code: server.link() });
    pair(&mut near, &mut far, 1);
    exchange(&mut near, &mut far, 1);
    far.walk(61.53, 30.21, None);
    for _ in 0..3 {
        exchange(&mut near, &mut far, 1);
        near.talk(MOMENT).await;
    }
    let me = far.game().me;
    until("сервер видит дальнего", || {
        server.app.game().unwrap().players.iter().any(|player| player.id == me && player.place.is_some())
    })
    .await;
    assert!(!server.app.phones.players().contains(&me));
}

#[tokio::test(flavor = "multi_thread")]
async fn phone_hands_its_squad_over() {
    let server = Server::new().await;
    let code = Code::decode(&server.link()).unwrap();
    assert_eq!(code.invite, None);
    let key = Seal::new(&code.server.unwrap().key);
    let squad = |name: &str| {
        let mut captain = Phone::new("Капитан");
        captain.event(Event::CreateSquad { name: name.into(), duration_secs: 3_600 });
        captain.game().code
    };
    let send = async |body: Vec<u8>| Client::new().post(format!("{}/join", server.address())).body(body).send().await.unwrap().status();

    let ours = squad("Северный");
    assert_eq!(send(Seal::new(&[0; 32]).close(ours.as_bytes())).await, StatusCode::FORBIDDEN);
    assert_eq!(send(key.close(b"hello")).await, StatusCode::BAD_REQUEST);
    // Чуть больше предела: на огромном теле сервер прервёт связь раньше, чем отправитель прочитает ответ.
    assert_eq!(send(vec![0; 5_000]).await, StatusCode::PAYLOAD_TOO_LARGE);
    assert!(!server.app.is_running());

    assert_eq!(send(key.close(ours.as_bytes())).await, StatusCode::NO_CONTENT);
    assert!(server.app.is_running());
    assert_eq!(server.app.game().unwrap().name, "Северный");
    // Тот же отряд ещё раз не беда, а чужой уже нельзя.
    assert_eq!(send(key.close(ours.as_bytes())).await, StatusCode::NO_CONTENT);
    assert_eq!(send(key.close(squad("Южный").as_bytes())).await, StatusCode::CONFLICT);
    // После этого ссылка уже с отрядом, и по ней можно войти.
    assert!(server.phone("Ворон").await.letters.contains_key("status"));
}

/// Кладёт на сервер карту KML, которая весит чуть больше `megabytes`.
fn add_map(server: &Server, name: &str, megabytes: usize) -> (String, Vec<u8>) {
    let weight = " ".repeat(megabytes * 1024 * 1024);
    let kml = format!("<kml><Placemark><Point><coordinates>30.2,61.5</coordinates></Point></Placemark>{weight}</kml>").into_bytes();
    let draft = server.app.maps.draft();
    std::fs::write(&draft, &kml).unwrap();
    (server.app.maps.add(&draft, name, None).unwrap(), kml)
}

#[tokio::test(flavor = "multi_thread")]
async fn shown_map_reaches_the_phone_in_parts() {
    let server = Server::with_squad().await;
    let mut phone = server.phone("Док").await;
    assert!(phone.letters.contains_key("maps") && phone.maps().is_empty());

    let (_, kml) = add_map(&server, "Полигон.kml", 2);
    phone.talk(WHILE).await;
    let map = phone.maps()[0].clone();
    let id = map["id"].as_str().unwrap();
    assert_eq!(id, Sha256::digest(&kml).iter().map(|byte| format!("{byte:02x}")).collect::<String>());
    assert_eq!(map, serde_json::json!({ "id": id, "name": "Полигон.kml", "bytes": kml.len(), "place": null, "opacity": 1.0 }));

    assert_eq!(phone.download(id, 0).await.unwrap(), kml);
    // Оборвалось после первой части: продолжаем со второй, номера прежние.
    assert_eq!(phone.download(id, 1).await.unwrap(), kml[1024 * 1024..]);
    assert_eq!(phone.download(id, 2).await.unwrap(), kml[2 * 1024 * 1024..]);
    assert_eq!(phone.ask_file(id, 3).await.status(), StatusCode::RANGE_NOT_SATISFIABLE);
    let sealed = phone.ask_file(id, 0).await.bytes().await.unwrap();
    assert_eq!(open_file(&Seal::new(&[1; 32]), &sealed, 0), None);
    assert_eq!(phone.ask_file("..%2F..%2Fsettings.json", 0).await.status(), StatusCode::NOT_FOUND);
}

#[tokio::test(flavor = "multi_thread")]
async fn moving_a_map_does_not_flood_the_squad() {
    let server = Server::with_squad().await;
    let (id, _) = add_map(&server, "Полигон.kml", 0);
    let mut phone = server.phone("Док").await;
    phone.talk(WHILE).await;
    let before = phone.maps()[0].clone();
    let count = phone.letters_read;

    for step in 1..=20 {
        server.app.maps.shift(&id, serde_json::from_value(serde_json::json!({ "scale": 1.0, "turn": f64::from(step), "dx": 0.0, "dy": 0.0 })).unwrap());
        phone.talk(Duration::from_millis(100)).await;
    }
    assert_eq!(phone.letters_read, count, "пока карту двигают, писем нет");
    phone.talk(WHILE).await;
    assert_eq!(phone.letters_read, count + 1);
    let after = phone.maps()[0].clone();
    assert_eq!((&after["id"], &after["place"]["turn"]), (&before["id"], &20.0.into()));

    server.app.maps.show(&id, false);
    phone.talk(WHILE).await;
    assert!(phone.maps().is_empty());
    assert_eq!(phone.ask_file(before["id"].as_str().unwrap(), 0).await.status(), StatusCode::NOT_FOUND);
}

#[tokio::test(flavor = "multi_thread")]
async fn only_four_phones_download_at_once() {
    let server = Server::with_squad().await;
    add_map(&server, "Полигон.kml", 32);
    let mut phone = server.phone("Док").await;
    phone.talk(WHILE).await;
    let id = phone.maps()[0]["id"].as_str().unwrap().to_owned();

    // Ответы не дочитываем: загрузки стоят и держат свои места.
    let mut running = Vec::new();
    for _ in 0..4 {
        running.push(phone.ask_file(&id, 0).await);
        assert_eq!(running.last().unwrap().status(), StatusCode::OK);
    }
    let refused = phone.ask_file(&id, 0).await;
    assert_eq!(refused.status(), StatusCode::SERVICE_UNAVAILABLE);
    assert!(refused.headers().contains_key("retry-after"));
    running.clear();
    tokio::time::sleep(MOMENT).await;
    assert_eq!(phone.ask_file(&id, 0).await.status(), StatusCode::OK);
}

#[tokio::test(flavor = "multi_thread")]
async fn phone_log_is_stored_under_its_number() {
    let server = Server::with_squad().await;
    let phone = server.phone("Док").await;
    let me = phone.game().me;
    let pack = |text: &[u8]| {
        let mut gzip = GzEncoder::new(Vec::new(), Compression::fast());
        gzip.write_all(text).unwrap();
        gzip.finish().unwrap()
    };
    let send = async |path: String, body: Vec<u8>| Client::new().post(format!("{}{path}", server.address())).body(body).send().await.unwrap().status();
    let line = br#"{"at":1,"level":"info","part":"app","event":"start","text":"one"}"#;
    let text = [&line[..], b"\nnot json\n"].concat();

    assert_eq!(send(format!("/logs?player={me}"), phone.seal().close(&pack(&text))).await, StatusCode::NO_CONTENT);
    // Без номера сервер узнаёт игрока по адресу его соединения.
    assert_eq!(send("/logs".into(), phone.seal().close(&pack(&text))).await, StatusCode::NO_CONTENT);
    let stored = std::fs::read(server.folder.join(format!("logs/phone-{me}.jsonl"))).unwrap();
    assert_eq!(stored, [&line[..], b"\n", &line[..], b"\n"].concat());

    assert_eq!(send(format!("/logs?player={me}"), Seal::new(&[7; 32]).close(&pack(&text))).await, StatusCode::FORBIDDEN);
    assert_eq!(send("/logs?player=..%2Fevil".into(), phone.seal().close(&pack(&text))).await, StatusCode::BAD_REQUEST);
    let bomb = phone.seal().close(&pack(&vec![b' '; 50 * 1024 * 1024]));
    assert_eq!(send(format!("/logs?player={me}"), bomb).await, StatusCode::PAYLOAD_TOO_LARGE);
}

#[tokio::test(flavor = "multi_thread")]
async fn flood_and_rubbish_do_not_bring_the_server_down() {
    use futures_util::{SinkExt, StreamExt};
    use tokio_tungstenite::tungstenite::Message;

    let server = Server::with_squad().await;
    let address = format!("{}/mesh", server.address()).replacen("http", "ws", 1);
    let (mut rude, _) = tokio_tungstenite::connect_async(&address).await.unwrap();
    for _ in 0..10_000 {
        if rude.send(Message::Binary(vec![0xAB; 64].into())).await.is_err() {
            break;
        }
    }
    let ended = tokio::time::timeout(Duration::from_secs(10), async { while let Some(Ok(_)) = rude.next().await {} }).await;
    assert!(ended.is_ok(), "болтуна надо было отключить");

    let (mut huge, _) = tokio_tungstenite::connect_async(&address).await.unwrap();
    let _ = huge.send(Message::Binary(vec![0; 1024 * 1024].into())).await;
    let ended = tokio::time::timeout(Duration::from_secs(10), async { while let Some(Ok(_)) = huge.next().await {} }).await;
    assert!(ended.is_ok(), "слишком большое сообщение");

    assert!(server.phone("Док").await.letters.contains_key("status"));
}

#[tokio::test(flavor = "multi_thread")]
async fn stopped_server_lets_phones_go_and_takes_them_back() {
    let server = Server::with_squad().await;
    let mut phone = server.phone("Док").await;
    let link = server.link();
    server.app.stop_server().await;
    phone.talk(MOMENT).await;
    assert!(!phone.is_connected());
    assert!(server.app.game().is_some(), "игра остаётся на компьютере");

    server.app.start_server().await.unwrap();
    assert_eq!(server.link(), link, "адрес прежний, ссылка тоже");
    assert!(!server.app.link_changed());
    assert!(phone.connect().await);
    phone.talk(MOMENT).await;
    assert!(server.app.phones.players().contains(&phone.game().me));
}

#[tokio::test(flavor = "multi_thread")]
async fn game_goes_on_after_the_computer_was_switched_off() {
    let first = Server::with_squad().await;
    let mut phone = first.phone("Док").await;
    phone.walk(61.52, 30.20, None);
    phone.talk(MOMENT).await;
    let me = phone.game().me;
    until("точка дошла", || first.app.game().unwrap().players.iter().any(|player| player.id == me && player.place.is_some())).await;
    let game = first.app.game().unwrap().id;
    until("точка в истории", || first.app.history.days(game, 0).unwrap().len() == 1).await;

    // Копия папки в том виде, в каком её оставил бы выключенный компьютер.
    let copy = first.folder.with_extension("copy");
    std::fs::create_dir_all(&copy).unwrap();
    for file in std::fs::read_dir(&first.folder).unwrap().flatten().filter(|file| file.path().is_file()) {
        std::fs::copy(file.path(), copy.join(file.file_name())).unwrap();
    }
    let second = Server::open(copy).await;
    assert!(second.app.is_running());
    assert_eq!(second.app.game().unwrap().name, "Полигон");
    assert_eq!(second.app.history.days(game, 0).unwrap().len(), 1);

    // Порт теперь другой, и телефоны, которых не было рядом, по прежней ссылке не придут.
    assert!(second.app.link_changed());
    second.app.link_seen();
    assert!(!second.app.link_changed());
    second.app.stop_server().await;
    second.app.start_server().await.unwrap();
    assert!(!second.app.link_changed(), "новую ссылку уже скопировали");
}
