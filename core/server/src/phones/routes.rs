use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::body::Bytes;
use axum::extract::ws::WebSocketUpgrade;
use axum::extract::{ConnectInfo, DefaultBodyLimit, Path, Query, State};
use axum::http::{header, StatusCode};
use axum::response::{Html, IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Extension, Router};
use serde::Deserialize;
use tokio::sync::Semaphore;
use tokio::time::timeout;

use super::limits::Throttle;
use super::{files, logs, socket};
use crate::app::{App, Handover};
use crate::journal::{self, Part};
use crate::seal::Seal;

/// Запечатанный код отряда укладывается с запасом.
const MAX_CODE_BYTES: usize = 4 * 1024;
const MAX_LOG_BYTES: usize = 1024 * 1024;
/// Телефону с плохой связью хватит, а повиснуть навсегда нельзя.
const BODY_WITHIN: Duration = Duration::from_secs(60);
const MAX_UPLOADS: usize = 16;

const OPEN_PAGE: &str = include_str!("../../web/open.html");

#[derive(Clone)]
struct Shared {
    app: Arc<App>,
    joins: Arc<Mutex<Throttle>>,
    uploads: Arc<Semaphore>,
    downloads: Arc<Semaphore>,
}

type Who = Extension<ConnectInfo<SocketAddr>>;

pub fn router(app: Arc<App>) -> Router {
    let shared = Shared {
        app,
        joins: Arc::new(Mutex::new(Throttle::new(0.5, 10.0))),
        uploads: Arc::new(Semaphore::new(MAX_UPLOADS)),
        downloads: Arc::new(Semaphore::new(files::AT_ONCE)),
    };
    Router::new()
        .route("/", get(open_page))
        .route("/mesh", get(mesh))
        .route("/join", post(join).layer(DefaultBodyLimit::max(MAX_CODE_BYTES)))
        .route("/logs", post(receive_log).layer(DefaultBodyLimit::max(MAX_LOG_BYTES)))
        .route("/files/{id}", get(send_file))
        .with_state(shared)
}

/// Её видит тот, кто открыл ссылку в браузере. Код отряда стоит после решётки, сюда он не приходит.
async fn open_page() -> impl IntoResponse {
    let rules = "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; frame-ancestors 'none'";
    ([(header::CONTENT_SECURITY_POLICY, rules), (header::REFERRER_POLICY, "no-referrer")], Html(OPEN_PAGE))
}

async fn mesh(State(shared): State<Shared>, Extension(ConnectInfo(from)): Who, upgrade: WebSocketUpgrade) -> Response {
    if !shared.app.is_running() {
        return StatusCode::SERVICE_UNAVAILABLE.into_response();
    }
    upgrade
        .max_message_size(socket::MAX_MESSAGE)
        .max_frame_size(socket::MAX_MESSAGE)
        .on_upgrade(move |socket| socket::talk(shared.app, socket, from.ip()))
}

/// Телефон передаёт отряд компьютеру, который ещё без отряда.
async fn join(State(shared): State<Shared>, body: Bytes) -> StatusCode {
    if !shared.joins.lock().unwrap().allow(1.0) {
        return StatusCode::TOO_MANY_REQUESTS;
    }
    let code = Seal::new(shared.app.settings.server_key()).open(&body).and_then(|code| String::from_utf8(code).ok());
    let Some(code) = code else {
        journal::warn(Part::Server, "join_refused", "Прислали отряд, закрытый чужим ключом", &[]);
        return StatusCode::FORBIDDEN;
    };
    match shared.app.take_squad(code).await {
        Handover::Done => StatusCode::NO_CONTENT,
        Handover::Busy => StatusCode::CONFLICT,
        Handover::Ended => StatusCode::GONE,
        Handover::Unreadable => StatusCode::BAD_REQUEST,
    }
}

#[derive(Deserialize)]
struct Sender {
    player: Option<u32>,
}

async fn receive_log(
    State(shared): State<Shared>,
    Extension(ConnectInfo(from)): Who,
    Query(sender): Query<Sender>,
    request: axum::extract::Request,
) -> StatusCode {
    let Ok(_place) = shared.uploads.try_acquire() else { return StatusCode::TOO_MANY_REQUESTS };
    let Ok(body) = timeout(BODY_WITHIN, axum::body::to_bytes(request.into_body(), MAX_LOG_BYTES)).await else {
        return StatusCode::REQUEST_TIMEOUT;
    };
    let Ok(body) = body else { return StatusCode::PAYLOAD_TOO_LARGE };
    let Some(seal) = shared.app.files_seal() else { return StatusCode::FORBIDDEN };
    let player = sender.player.or_else(|| shared.app.phones.player_at(from.ip()));
    let folder = shared.app.folder.join("logs");
    match tokio::task::spawn_blocking(move || logs::store(&folder, &seal, player, &body)).await {
        Ok(Ok(())) => StatusCode::NO_CONTENT,
        Ok(Err(refused)) => refused,
        Err(_) => StatusCode::INTERNAL_SERVER_ERROR,
    }
}

/// С какой части продолжить оборванную загрузку.
#[derive(Deserialize)]
struct Resume {
    #[serde(default)]
    from: u32,
}

async fn send_file(
    State(shared): State<Shared>,
    Extension(ConnectInfo(from)): Who,
    Path(id): Path<String>,
    Query(resume): Query<Resume>,
) -> Response {
    let (Some(seal), Some(path)) = (shared.app.files_seal(), shared.app.maps.shared_file(&id)) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let Ok(place) = shared.downloads.try_acquire_owned() else {
        return (StatusCode::SERVICE_UNAVAILABLE, [(header::RETRY_AFTER, "10")]).into_response();
    };
    let app = shared.app;
    let by_link = app.came_by_link(from.ip());
    files::send(path, resume.from, seal, place, move |bytes| app.phones.count(bytes, false, by_link)).await
}
