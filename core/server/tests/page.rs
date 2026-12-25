//! Страница отдаёт секреты только себе самой.

mod support;

use futures_util::StreamExt;
use meshmap_server::page;
use reqwest::{Client, Method, StatusCode};
use support::Server;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;

/// Адрес страницы без ключа и сам ключ.
async fn open(server: &Server) -> (String, String) {
    let address = page::serve(server.app.clone()).await.unwrap();
    let (address, key) = address.split_once("/#").unwrap();
    (address.to_owned(), key.to_owned())
}

#[tokio::test(flavor = "multi_thread")]
async fn strangers_get_nothing() {
    let server = Server::with_squad().await;
    let (address, key) = open(&server).await;
    let ask = async |method: Method, path: &str, headers: &[(&'static str, &str)]| {
        let request = Client::new().request(method, format!("{address}{path}"));
        headers.iter().fold(request, |request, (name, value)| request.header(*name, *value)).send().await.unwrap().status()
    };
    let key = ("x-meshmap-key", key.as_str());

    assert_eq!(ask(Method::GET, "/", &[]).await, StatusCode::OK);
    assert_eq!(ask(Method::POST, "/api/server/stop", &[]).await, StatusCode::UNAUTHORIZED);
    assert_eq!(ask(Method::POST, "/api/server/stop", &[("x-meshmap-key", "00000000000000000000000000000000")]).await, StatusCode::UNAUTHORIZED);
    // Даже с ключом: чужой сайт, чужое имя в DNS, запрос из чужой вкладки.
    assert_eq!(ask(Method::POST, "/api/server/stop", &[key, ("origin", "https://evil.example")]).await, StatusCode::FORBIDDEN);
    assert_eq!(ask(Method::GET, "/", &[("host", "evil.example:47700")]).await, StatusCode::FORBIDDEN);
    assert_eq!(ask(Method::GET, "/", &[("sec-fetch-site", "cross-site"), ("sec-fetch-mode", "no-cors")]).await, StatusCode::FORBIDDEN);
    assert!(server.app.is_running());

    assert_eq!(ask(Method::POST, "/api/server/stop", &[key, ("origin", &address)]).await, StatusCode::NO_CONTENT);
    assert!(!server.app.is_running());
}

#[tokio::test(flavor = "multi_thread")]
async fn live_state_needs_the_key_and_then_tells_everything() {
    let server = Server::with_squad().await;
    let (address, key) = open(&server).await;
    let live = format!("{address}/api/live").replacen("http", "ws", 1);
    assert!(tokio_tungstenite::connect_async(&live).await.is_err());

    let mut request = live.into_client_request().unwrap();
    request.headers_mut().insert("sec-websocket-protocol", format!("meshmap, key.{key}").parse().unwrap());
    let (mut socket, _) = tokio_tungstenite::connect_async(request).await.unwrap();
    let mut state = serde_json::Map::new();
    while state.len() < 7 {
        let text = socket.next().await.unwrap().unwrap().into_text().unwrap();
        state.append(serde_json::from_str::<serde_json::Value>(&text).unwrap().as_object_mut().unwrap());
    }
    assert_eq!(state["game"]["name"], "Полигон");
    assert_eq!(state["server"]["link"], server.link());
    assert_eq!(state["server"]["qr"]["cells"].as_str().unwrap().len() as u64, state["server"]["qr"]["side"].as_u64().unwrap().pow(2));
    // Проверка идёт на 127.0.0.1, и страница обязана сказать, что телефонам сюда не попасть.
    assert_eq!((&state["server"]["reach"], &state["server"]["hadPhones"]), (&"onlyHere".into(), &false.into()));
    assert_eq!(state["tunnel"]["phase"], "off");
    assert_eq!(state["update"]["phase"], "idle");
}
