//! Обновление целиком: настоящая программа в своей папке и подставной сервер с выпусками.

mod support;

use std::convert::Infallible;
use std::io::{BufRead, BufReader};
use std::os::windows::io::AsRawHandle;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::body::{Body, Bytes};
use axum::extract::State;
use axum::http::StatusCode;
use axum::routing::get;
use axum::{Json, Router};
use futures_util::{stream, StreamExt};
use meshmap_server::system::job::Leash;
use reqwest::Client;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use support::until;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;

/// Что отдаёт подставной GitHub.
#[derive(Clone, Default)]
struct Shelf {
    /// `None`: выпусков ещё нет.
    release: Option<Value>,
    file: Bytes,
    /// Файл начинает скачиваться и замирает.
    stuck: bool,
}

type Shared = Arc<Mutex<Shelf>>;

async fn latest(State(shelf): State<Shared>) -> Result<Json<Value>, StatusCode> {
    shelf.lock().unwrap().release.clone().map(Json).ok_or(StatusCode::NOT_FOUND)
}

async fn file(State(shelf): State<Shared>) -> Body {
    let Shelf { file, stuck, .. } = shelf.lock().unwrap().clone();
    if stuck {
        Body::from_stream(stream::iter([Ok::<_, Infallible>(file.slice(..1000))]).chain(stream::pending()))
    } else {
        Body::from(file)
    }
}

/// Программа, запущенная из своей папки. Вместе с проверкой закроется и та, что придёт ей на смену.
struct Program {
    process: Child,
    folder: PathBuf,
    address: String,
    key: String,
    _leash: Leash,
}

impl Program {
    fn start(releases: &str) -> Self {
        let folder = std::env::temp_dir().join(format!("meshmap-update-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let program = folder.join("meshmap.exe");
        std::fs::copy(env!("CARGO_BIN_EXE_meshmap"), &program).unwrap();
        let mut process = Command::new(program)
            .arg("--no-browser")
            .envs([("MESHMAP_HOST", "127.0.0.1"), ("MESHMAP_PORTS", "43900,43950"), ("MESHMAP_RELEASES", releases)])
            .env("MESHMAP_DATA", folder.join("data"))
            .stdout(Stdio::piped())
            .spawn()
            .unwrap();
        let leash = Leash::tie(process.as_raw_handle());
        let mut line = String::new();
        BufReader::new(process.stdout.take().unwrap()).read_line(&mut line).unwrap();
        let (address, key) = line.trim().split_once("/#").unwrap();
        Self { process, folder, address: address.into(), key: key.into(), _leash: leash }
    }

    async fn post(&self, path: &str, body: Value) -> reqwest::Response {
        let request = Client::new().post(format!("{}{path}", self.address)).header("x-meshmap-key", &self.key);
        request.header("content-type", "application/json").body(body.to_string()).send().await.unwrap()
    }

    async fn check(&self) -> Value {
        serde_json::from_slice(&self.post("/api/update/check", json!({})).await.bytes().await.unwrap()).unwrap()
    }

    /// Раздел состояния, каким его видит страница. `None`: программа сейчас не отвечает.
    async fn section(&self, name: &str) -> Option<Value> {
        let mut request = format!("{}/api/live", self.address).replacen("http", "ws", 1).into_client_request().unwrap();
        request.headers_mut().insert("sec-websocket-protocol", format!("meshmap, key.{}", self.key).parse().unwrap());
        let (mut socket, _) = tokio_tungstenite::connect_async(request).await.ok()?;
        loop {
            let text = socket.next().await?.ok()?.into_text().ok()?;
            if let Some(section) = serde_json::from_str::<Value>(&text).unwrap().get(name) {
                return Some(section.clone());
            }
        }
    }

    async fn wait_for(&self, name: &str, field: &str, value: Value) -> Value {
        for _ in 0..600 {
            if let Some(section) = self.section(name).await.filter(|section| section[field] == value) {
                return section;
            }
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
        panic!("не дождались {name}.{field} = {value}, сейчас {:?}", self.section(name).await);
    }
}

fn release(server: &str, size: usize, digest: Option<&str>) -> Option<Value> {
    let asset = json!({ "name": "meshmap-99.0.1-windows.exe", "browser_download_url": format!("{server}/file"), "size": size, "digest": digest });
    Some(json!({ "tag_name": "v99.0.1", "assets": [asset] }))
}

fn names(folder: &Path) -> Vec<String> {
    let mut names: Vec<_> = std::fs::read_dir(folder).unwrap().map(|file| file.unwrap().file_name().into_string().unwrap()).collect();
    names.sort();
    names
}

#[tokio::test(flavor = "multi_thread")]
async fn program_replaces_itself_and_goes_on() {
    let shelf = Shared::default();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let github = format!("http://{}", listener.local_addr().unwrap());
    let routes = Router::new().route("/latest", get(latest)).route("/file", get(file)).with_state(shelf.clone());
    tokio::spawn(async move { axum::serve(listener, routes).await });
    let mut program = Program::start(&format!("{github}/latest"));
    let exe = program.folder.join("meshmap.exe");
    let before = std::fs::read(&exe).unwrap();
    // Та же программа с хвостом: Windows его не замечает, а файл уже другой.
    let after = Bytes::from([before.as_slice(), b"new version"].concat());
    let digest = format!("sha256:{}", Sha256::digest(&after).iter().map(|byte| format!("{byte:02x}")).collect::<String>());
    let offer = |digest, stuck| *shelf.lock().unwrap() = Shelf { release: release(&github, after.len(), digest), file: after.clone(), stuck };

    assert_eq!(program.post("/api/squad/create", json!({ "name": "Полигон", "computer": "Штаб" })).await.status(), StatusCode::NO_CONTENT);
    let link = program.wait_for("server", "running", true.into()).await["link"].clone();

    // Чужому сайту и запросу без ключа обновлять нечего.
    let stranger = Client::new().post(format!("{}/api/update/install", program.address));
    assert_eq!(stranger.send().await.unwrap().status(), StatusCode::UNAUTHORIZED);
    let stranger = Client::new().post(format!("{}/api/update/install", program.address)).header("x-meshmap-key", &program.key);
    assert_eq!(stranger.header("origin", "https://evil.example").send().await.unwrap().status(), StatusCode::FORBIDDEN);

    assert_eq!(program.check().await["phase"], "latest", "выпусков нет");

    // Без контрольной суммы и с чужой суммой ничего не ставится.
    offer(None, false);
    assert_eq!(program.check().await, json!({ "phase": "found", "version": "99.0.1", "size": after.len(), "canCheck": false }));
    program.post("/api/update/install", json!({})).await;
    program.wait_for("update", "phase", "failed".into()).await;
    let wrong = format!("sha256:{}", "00".repeat(32));
    offer(Some(&wrong), false);
    assert_eq!(program.check().await["canCheck"], true);
    program.post("/api/update/install", json!({})).await;
    program.wait_for("update", "phase", "failed".into()).await;

    // Отменённая загрузка возвращает к предложению.
    offer(Some(&digest), true);
    assert_eq!(program.check().await["phase"], "found");
    program.post("/api/update/install", json!({})).await;
    program.wait_for("update", "phase", "downloading".into()).await;
    program.post("/api/update/cancel", json!({})).await;
    program.wait_for("update", "phase", "found".into()).await;
    assert!(std::fs::read(&exe).unwrap() == before);
    assert_eq!(names(&program.folder), ["data", "meshmap.exe"]);
    assert!(!names(&program.folder.join("data")).contains(&"update.exe.part".into()));

    offer(Some(&digest), false);
    program.post("/api/update/install", json!({})).await;
    // Отладочная программа весит сотни мегабайт, и проверяется её сумма небыстро.
    program.wait_for("update", "phase", "restarting".into()).await;
    until("прежняя программа закрылась", || program.process.try_wait().unwrap().is_some_and(|status| status.success())).await;
    assert!(std::fs::read(&exe).unwrap() == after);

    // Новая отвечает на том же месте по тому же ключу, и сервер снова работает.
    program.wait_for("update", "phase", "idle".into()).await;
    let server = program.wait_for("server", "running", true.into()).await;
    assert_eq!(server["link"], link);
    until("прежний файл убран", || names(&program.folder) == ["data", "meshmap.exe"]).await;

    let folder = program.folder.clone();
    drop(program);
    until("папка освободилась", || std::fs::remove_dir_all(&folder).is_ok()).await;
}
