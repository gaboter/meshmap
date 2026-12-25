//! Туннель проверяем на подставном клиенте: наружу ничего не открывается.

mod support;

use std::path::PathBuf;
use std::process::Command;
use std::time::Duration;

use meshmap_crypto::Code;
use support::{until, Server};

/// Собранный пример лежит рядом с программой.
fn stand_in() -> PathBuf {
    let built = Command::new(env!("CARGO")).args(["build", "--offline", "-p", "meshmap-server", "--example", "fake_xtunnel", "--message-format=json"]).output();
    let messages = String::from_utf8(built.unwrap().stdout).unwrap();
    let programs = messages.lines().filter_map(|line| serde_json::from_str::<serde_json::Value>(line).ok());
    programs.filter_map(|message| Some(PathBuf::from(message["executable"].as_str()?))).last().expect("пример собрался")
}

#[tokio::test(flavor = "multi_thread")]
async fn link_works_through_the_tunnel() {
    std::env::set_var("MESHMAP_XTUNNEL", stand_in());
    let server = Server::with_squad().await;
    let phase = || serde_json::to_value(server.app.tunnel.view()).unwrap()["phase"].clone();
    let addresses = || Code::decode(&server.link()).unwrap().server.unwrap().addresses;
    let before = addresses();

    server.app.enable_tunnel(Some("bad-key")).unwrap();
    until("ключ не подошёл", || phase() == "badKey").await;
    assert!(server.app.enable_tunnel(Some("--help")).is_err());

    server.app.enable_tunnel(Some("good-secret-key")).unwrap();
    until("туннель работает", || phase() == "working").await;
    until("внешний адрес первый в ссылке", || addresses().len() == 2).await;
    assert_eq!(addresses()[1..], before);
    assert!(!server.app.link_changed(), "прежний адрес тоже работает");

    // Телефон приходит через туннель и считается пришедшим по ссылке.
    let mut phone = server.phone("Док").await;
    phone.talk(Duration::from_millis(500)).await;
    assert_eq!(server.app.phones.by_link(), 1);

    // Ключ на диске только закрытый.
    let settings = std::fs::read_to_string(server.folder.join("settings.json")).unwrap();
    assert!(!settings.contains("good-secret-key"));

    server.app.disable_tunnel();
    until("адрес убрали", || addresses() == before).await;
    assert!(server.app.link_changed(), "ссылка с внешним адресом больше не работает");

    // Внешнего адреса больше нет, но телефон помнит и местный.
    phone.disconnect();
    assert!(phone.connect().await);
    phone.talk(Duration::from_millis(500)).await;
    assert_eq!((server.app.phones.players().len(), server.app.phones.by_link()), (1, 0));
}
