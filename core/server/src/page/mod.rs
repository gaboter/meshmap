//! Страница с картой: её видит только браузер на этом же компьютере.
//!
//! Договор со страницей:
//! - `GET /` и файлы страницы открыты, секретов в них нет;
//! - всё остальное требует ключ сеанса. Он приходит странице в адресе после решётки и уходит
//!   в заголовке `X-Meshmap-Key`, а для WebSocket в подпротоколе `key.<ключ>`;
//! - `GET /api/live` (WebSocket) присылает состояние разделами: `{"game": …}`, `{"server": …}`.
//!   Сначала все разделы, потом только изменившиеся, см. [`board`];
//!   У игрока `color` это номер в палитре `web/js/lib/colors.js`. У сервера `reach` говорит, дойдут ли
//!   телефоны (`clear`, `onlyHere`, `noRule`, `forbidden`), а `hadPhones`, приходил ли хоть один;
//! - `POST /api/…` с JSON это просьбы человека, см. [`requests`]. Ответ 204 или `{"error": "текст"}`.
//!   `/api/server/allow-phones` ждёт, пока человек ответит в окне Windows, а `/api/update/check`
//!   ждёт GitHub и отвечает тем же, что лежит в разделе `update`;
//! - `GET /api/history/…` история, числа подряд описаны в [`crate::history::Day`];
//! - `/api/maps/…` свои карты, `/tiles/…` плитки обычной карты.

mod assets;
mod board;
mod guard;
mod history;
mod live;
mod maps;
mod requests;

use std::io;
use std::net::Ipv4Addr;
use std::sync::Arc;

use axum::extract::{Path, State};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{middleware, Json, Router};
use tokio::net::TcpListener;

pub use guard::PageKey;

use crate::app::{App, Problem};
use crate::tiles::{Layer, Shown, Tile};
use board::Board;

const PORTS_TO_TRY: u16 = 50;

#[derive(Clone)]
struct Page {
    app: Arc<App>,
    board: Arc<Board>,
    /// Адрес страницы вместе с ключом.
    address: Arc<str>,
}

/// Открывает страницу и возвращает её адрес вместе с ключом сеанса.
pub async fn serve(app: Arc<App>) -> io::Result<String> {
    let mut listener = Err(io::ErrorKind::AddrInUse.into());
    for port in app.ports.page..=app.ports.page.saturating_add(PORTS_TO_TRY) {
        listener = TcpListener::bind((Ipv4Addr::LOCALHOST, port)).await;
        if listener.is_ok() {
            break;
        }
    }
    open(app, listener?, PageKey::new())
}

/// Открывает страницу там же, где она была до обновления: вкладка в браузере найдёт её сама.
/// Если место заняли, страница откроется на новом.
pub async fn serve_again(app: Arc<App>, address: &str) -> io::Result<String> {
    let known = address.strip_prefix("http://127.0.0.1:").and_then(|rest| rest.split_once("/#"));
    if let Some((port, key)) = known.and_then(|(port, key)| Some((port.parse::<u16>().ok()?, PageKey::again(key)?))) {
        if let Ok(listener) = TcpListener::bind((Ipv4Addr::LOCALHOST, port)).await {
            return open(app, listener, key);
        }
    }
    serve(app).await
}

fn open(app: Arc<App>, listener: TcpListener, key: PageKey) -> io::Result<String> {
    let port = listener.local_addr()?.port();
    let address = key.address(port);
    let routes = router(app, port, key);
    tokio::spawn(async move { axum::serve(listener, routes).await });
    Ok(address)
}

/// `port` нужен, чтобы отличить свою страницу от чужого сайта.
pub fn router(app: Arc<App>, port: u16, key: PageKey) -> Router {
    let page = Page { board: Board::start(app.clone()), app, address: key.address(port).into() };
    let secret = Router::new()
        .route("/api/live", get(live::live))
        .route("/api/picture/{name}", get(requests::picture))
        .route("/api/search", get(requests::search))
        .route("/api/journal", post(requests::write_journal))
        .route("/api/squad/{wish}", post(requests::squad))
        .route("/api/server/{wish}", post(requests::server))
        .route("/api/tunnel/{wish}", post(requests::tunnel))
        .route("/api/update/{wish}", post(requests::update))
        .route("/api/game", post(requests::game))
        .route("/api/offline/{wish}", post(requests::offline))
        .route("/api/history/days", get(history::days))
        .route("/api/history/points", get(history::points))
        .route("/tiles/{layer}/{zoom}/{x}/{y}", get(tile))
        .merge(maps::router())
        .route_layer(middleware::from_fn_with_state(Arc::new(key), guard::check_key));
    Router::new().merge(secret).fallback(assets::file).layer(middleware::from_fn_with_state(port, guard::check_origin)).with_state(page)
}

/// Ошибка, которую страница покажет человеку.
impl IntoResponse for Problem {
    fn into_response(self) -> Response {
        (StatusCode::BAD_REQUEST, Json(serde_json::json!({ "error": self.0 }))).into_response()
    }
}

async fn tile(State(page): State<Page>, Path((layer, zoom, x, y)): Path<(Layer, u8, u32, u32)>) -> Response {
    let tile = Tile { layer, zoom, x, y };
    if !tile.exists() {
        return StatusCode::NOT_FOUND.into_response();
    }
    match page.app.tiles.show(tile, page.app.settings.get().save_viewed).await {
        Shown::Tile(data) if layer == Layer::Satellite => ([(header::CACHE_CONTROL, "private, max-age=86400")], data).into_response(),
        Shown::Tile(data) => {
            let headers = [
                (header::CONTENT_TYPE, "application/vnd.mapbox-vector-tile"),
                (header::CONTENT_ENCODING, "gzip"),
                (header::CACHE_CONTROL, "private, max-age=86400"),
            ];
            (headers, data).into_response()
        }
        Shown::Empty => StatusCode::NO_CONTENT.into_response(),
        Shown::Missing => StatusCode::NOT_FOUND.into_response(),
    }
}
