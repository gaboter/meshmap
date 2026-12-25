use axum::body::Body;
use axum::extract::{Path, Query, State};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use futures_util::StreamExt;
use serde::Deserialize;
use tokio::io::AsyncWriteExt;

use super::Page;
use crate::app::Problem;
use crate::maps::{Drawing, Move, NotAMap, Spot};

/// Самое большое, что бывает: готовые плитки большого полигона.
const MAX_FILE: u64 = 4 * 1024 * 1024 * 1024;

pub fn router() -> Router<Page> {
    Router::new()
        .route("/api/maps", post(add))
        .route("/api/maps/{id}", delete(remove))
        .route("/api/maps/{id}/look", post(look))
        .route("/api/maps/{id}/send", post(send).delete(stop_sending))
        .route("/api/maps/{id}/drawing", get(drawing))
        .route("/api/maps/{id}/thumbnail", get(thumbnail))
        .route("/api/maps/{id}/images/{number}", get(image))
        .route("/api/maps/{id}/tiles/{zoom}/{x}/{y}", get(tile))
}

impl From<NotAMap> for Problem {
    fn from(reason: NotAMap) -> Self {
        Self(reason.0)
    }
}

#[derive(Deserialize)]
pub struct New {
    name: String,
    lon: f64,
    lat: f64,
    span: f64,
}

/// Файл идёт телом запроса прямо на диск. Ответ: номер новой карты.
async fn add(State(page): State<Page>, Query(new): Query<New>, body: Body) -> Result<Json<String>, Problem> {
    let draft = page.app.maps.draft();
    let received = receive(body, &draft).await;
    if let Err(error) = received {
        let _ = tokio::fs::remove_file(&draft).await;
        return Err(Problem(format!("Файл не загрузился: {error}")));
    }
    let spot = Spot { lon: new.lon, lat: new.lat, span: new.span };
    let added = tokio::task::spawn_blocking(move || page.app.maps.add(&draft, &new.name, Some(spot))).await;
    Ok(Json(added.map_err(|_| Problem("Карта не открылась.".into()))??))
}

async fn receive(body: Body, draft: &std::path::Path) -> std::io::Result<()> {
    let mut file = tokio::fs::File::create(draft).await?;
    let mut body = body.into_data_stream();
    let mut size = 0;
    while let Some(chunk) = body.next().await {
        let chunk = chunk.map_err(std::io::Error::other)?;
        size += chunk.len() as u64;
        if size > MAX_FILE {
            return Err(std::io::Error::other("больше 4 ГБ"));
        }
        file.write_all(&chunk).await?;
    }
    file.flush().await
}

async fn remove(State(page): State<Page>, Path(id): Path<String>) -> StatusCode {
    page.app.maps.delete(&id);
    StatusCode::NO_CONTENT
}

/// Как карта лежит у себя на компьютере. Чего нет, то не меняется.
#[derive(Deserialize)]
struct Look {
    shown: Option<bool>,
    opacity: Option<f32>,
    shift: Option<Move>,
}

async fn look(State(page): State<Page>, Path(id): Path<String>, Json(look): Json<Look>) -> StatusCode {
    let maps = &page.app.maps;
    look.shown.into_iter().for_each(|shown| maps.show(&id, shown));
    look.opacity.into_iter().for_each(|opacity| maps.set_opacity(&id, opacity));
    look.shift.into_iter().for_each(|shift| maps.shift(&id, shift));
    StatusCode::NO_CONTENT
}

async fn send(State(page): State<Page>, Path(id): Path<String>) -> Result<StatusCode, Problem> {
    let sent = tokio::task::spawn_blocking(move || page.app.send_map(&id)).await;
    sent.map_err(|_| Problem("Карта не отправилась.".into()))??;
    Ok(StatusCode::NO_CONTENT)
}

async fn stop_sending(State(page): State<Page>, Path(id): Path<String>) -> StatusCode {
    page.app.maps.stop_sending(&id);
    StatusCode::NO_CONTENT
}

async fn drawing(State(page): State<Page>, Path(id): Path<String>) -> Result<Json<Drawing>, StatusCode> {
    page.app.maps.drawing(&id).map(Json).ok_or(StatusCode::NOT_FOUND)
}

async fn thumbnail(State(page): State<Page>, Path(id): Path<String>) -> Response {
    picture(page.app.maps.thumbnail(&id)).await
}

async fn image(State(page): State<Page>, Path((id, number)): Path<(String, usize)>) -> Response {
    picture(page.app.maps.image(&id, number)).await
}

async fn tile(State(page): State<Page>, Path((id, zoom, x, y)): Path<(String, u8, u32, u32)>) -> Response {
    let found = tokio::task::spawn_blocking(move || page.app.maps.tile(&id, zoom, x, y)).await;
    found.ok().flatten().map_or(StatusCode::NO_CONTENT.into_response(), as_picture)
}

async fn picture(path: Option<std::path::PathBuf>) -> Response {
    let Some(path) = path else { return StatusCode::NOT_FOUND.into_response() };
    tokio::fs::read(path).await.map_or(StatusCode::NOT_FOUND.into_response(), as_picture)
}

/// Файлы пришли неизвестно откуда, поэтому тип пишем сами и только картиночный.
fn as_picture(bytes: Vec<u8>) -> Response {
    let kind = match bytes.first() {
        Some(0x89) => "image/png",
        Some(0xFF) => "image/jpeg",
        _ => "image/webp",
    };
    ([(header::CONTENT_TYPE, kind), (header::CACHE_CONTROL, "private, max-age=3600")], bytes).into_response()
}
