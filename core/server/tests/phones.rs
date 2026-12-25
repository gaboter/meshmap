//! Телефоны и сервер разговаривают через настоящий WebSocket.

mod support;

use std::io::Write;
use std::time::Duration;

use flate2::write::GzEncoder;
use flate2::Compression;
use meshmap_crypto::Code;
use meshmap_engine::{Event, VitalsType};
use meshmap_server::seal::Seal;
use reqwest::{Client, StatusCode};
use support::phone::{exchange, pair, Phone};
use support::{until, Server};

const MOMENT: Duration = Duration::from_millis(400);
/// Сервер копит новости и рассылает их раз в секунду.
const WHILE: Duration = Duration::from_millis(1500);

#[tokio::test(flavor = "multi_thread")]
async fn two_phones_see_each_other_through_the_server() {
    let server = Server::with_squad().await;
    let (mut raven, mut doc) = (server.phone("Ворон").await, server.phone("Док").await);
    raven.walk(61.52, 30.20, Some(90.0));
    raven.event(Event::SetVitals { vitals: VitalsType::Wounded });
    raven.talk(MOMENT).await;
    doc.talk(WHILE).await;

    let seen = doc.game().players.into_iter().find(|player| player.callsign.as_deref() == Some("Ворон")).expect("Док видит Ворона");
    let place = seen.place.unwrap();
    assert!((place.lat - 61.52).abs() < 1e-4 && (place.lon - 30.20).abs() < 1e-4);
    assert_eq!(seen.vitals, VitalsType::Wounded);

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
    assert_eq!(send(vec![0; 100_000]).await, StatusCode::PAYLOAD_TOO_LARGE);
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

#[tokio::test(flavor = "multi_thread")]
async fn map_reaches_the_phone_in_parts() {
    let server = Server::with_squad().await;
    let mut phone = server.phone("Док").await;
    assert_eq!(phone.letters["files"]["files"], serde_json::json!([]));

    // Три мегабайта точек: файл займёт несколько частей.
    let pins = "<Placemark><name>Точка с длинным названием для веса</name><Point><coordinates>30.2,61.5</coordinates></Point></Placemark>".repeat(24_000);
    let kml = format!("<kml><Document>{pins}</Document></kml>");
    assert!(kml.len() > 2 * 1024 * 1024);
    let draft = server.app.maps.draft();
    std::fs::write(&draft, &kml).unwrap();
    let id = server.app.maps.add(&draft, "Полигон.kml", None).unwrap();
    server.app.send_map(&id).unwrap();
    phone.talk(WHILE).await;

    let file = phone.letters["files"]["files"][0].clone();
    assert_eq!((file["name"].as_str(), file["bytes"].as_u64()), (Some("Полигон.kml"), Some(kml.len() as u64)));
    let address = format!("{}/files/{}", server.address(), file["id"].as_str().unwrap());
    let sealed = Client::new().get(address).send().await.unwrap().bytes().await.unwrap();
    assert_eq!(open_file(&phone.seal(), &sealed).as_deref(), Some(kml.as_bytes()));
    assert_eq!(open_file(&Seal::new(&[1; 32]), &sealed), None);

    let stranger = Client::new().get(format!("{}/files/..%2F..%2Fsettings.json", server.address())).send().await.unwrap();
    assert_eq!(stranger.status(), StatusCode::NOT_FOUND);
}

/// Собирает файл так, как это делает телефон.
fn open_file(seal: &Seal, mut sealed: &[u8]) -> Option<Vec<u8>> {
    let mut plain = Vec::new();
    for number in 0.. {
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
}
