use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::Json;
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use meshmap_engine::{Answer, Event, MarkerType, Query as Question};
use serde::Deserialize;

use super::Page;
use crate::app::Problem;
use crate::journal::{self, Part};
use crate::search::Found;
use crate::tiles::{Area, Estimate};

type Done = Result<StatusCode, Problem>;
const DONE: Done = Ok(StatusCode::NO_CONTENT);

/// Страница прислала не то, что мы ждём. Человек этого не увидит, если страница и программа одной версии.
fn unclear() -> Problem {
    Problem("Страница устарела. Обновите её.".into())
}

fn read<T: for<'a> Deserialize<'a>>(body: &Bytes) -> Result<T, Problem> {
    serde_json::from_slice(body).map_err(|_| unclear())
}

pub async fn squad(State(page): State<Page>, Path(wish): Path<String>, body: Bytes) -> Done {
    #[derive(Deserialize)]
    struct New {
        name: String,
        computer: String,
    }
    #[derive(Deserialize)]
    struct Known {
        game: i64,
    }
    let app = &page.app;
    match wish.as_str() {
        "create" => {
            let New { name, computer } = read(&body)?;
            app.create_squad(&name, &computer).await?;
        }
        "open" => app.open_game(read::<Known>(&body)?.game).await?,
        "solo" => app.open_solo().await?,
        "leave" => app.leave().await?,
        _ => return Err(unclear()),
    }
    DONE
}

pub async fn server(State(page): State<Page>, Path(wish): Path<String>, body: Bytes) -> Done {
    #[derive(Deserialize)]
    struct Switch {
        on: bool,
    }
    let app = &page.app;
    match wish.as_str() {
        "start" => app.start_server().await?,
        "stop" => app.stop_server().await,
        "keep-awake" => app.keep_awake(read::<Switch>(&body)?.on),
        "autostart" => {
            let failed = |error| Problem(format!("Windows не разрешила: {error}"));
            app.autostart.set(read::<Switch>(&body)?.on).map_err(failed)?;
        }
        "link-seen" => app.link_seen(),
        "allow-phones" => app.allow_phones().await?,
        _ => return Err(unclear()),
    }
    DONE
}

pub async fn tunnel(State(page): State<Page>, Path(wish): Path<String>, body: Bytes) -> Done {
    #[derive(Deserialize)]
    struct Enable {
        key: Option<String>,
    }
    let app = &page.app;
    match wish.as_str() {
        "enable" => app.enable_tunnel(read::<Enable>(&body)?.key.as_deref())?,
        "disable" => app.disable_tunnel(),
        "retry" => app.tunnel.retry(),
        "forget-key" => app.tunnel.forget_key(),
        _ => return Err(unclear()),
    }
    DONE
}

pub async fn update(State(page): State<Page>, Path(wish): Path<String>) -> Result<Response, Problem> {
    let update = &page.app.update;
    match wish.as_str() {
        "check" => return Ok(Json(update.check().await).into_response()),
        "install" => update.install(page.address.clone()),
        "cancel" => update.cancel(),
        _ => return Err(unclear()),
    }
    Ok(StatusCode::NO_CONTENT.into_response())
}

/// Просьбы, которые целиком выполняет ядро.
#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Play {
    PlaceMarker { lat: f64, lon: f64, kind: MarkerType, lifetime_secs: u32 },
    RemoveMarker { slot: u16 },
    ProlongMarker { author: u32, slot: u16, by_secs: u32 },
    WatchTrail { player: u32, on: bool },
    WatchTrails { on: bool },
}

pub async fn game(State(page): State<Page>, Json(play): Json<Play>) -> Done {
    let event = match play {
        Play::PlaceMarker { lat, lon, kind, lifetime_secs } => Event::PlaceMarker { lat, lon, kind, lifetime_secs },
        Play::RemoveMarker { slot } => Event::RemoveMarker { slot },
        Play::ProlongMarker { author, slot, by_secs } => Event::ProlongMarker { author, slot, by_secs },
        Play::WatchTrail { player, on } => Event::WatchTrail { player, on },
        Play::WatchTrails { on } => Event::WatchTrails { on },
    };
    page.app.core.request(event).await?;
    DONE
}

pub async fn offline(State(page): State<Page>, Path(wish): Path<String>, body: Bytes) -> Result<Response, Problem> {
    #[derive(Deserialize)]
    struct New {
        name: String,
        area: Area,
    }
    #[derive(Deserialize)]
    struct Known {
        id: i64,
    }
    #[derive(Deserialize)]
    struct Switch {
        on: bool,
    }
    let regions = page.app.tiles.regions();
    let failed = |error: rusqlite::Error| Problem(format!("База карт не отвечает: {error}"));
    match wish.as_str() {
        "estimate" => {
            let estimate: Estimate = regions.estimate(&read(&body)?);
            return Ok(Json(estimate).into_response());
        }
        "download" => {
            let New { name, area } = read(&body)?;
            let name = if name.trim().is_empty() { "Область".into() } else { name.trim().chars().take(60).collect::<String>() };
            if !regions.add(&name, area).map_err(failed)? {
                return Err(Problem("Область слишком большая. Сделайте рамку меньше.".into()));
            }
        }
        "delete" => {
            let Known { id } = read(&body)?;
            tokio::task::spawn_blocking(move || page.app.tiles.regions().delete(id)).await.map_err(|_| unclear())?.map_err(failed)?;
        }
        "save-viewed" => page.app.settings.change(|values| if let Ok(Switch { on }) = read(&body) { values.save_viewed = on }),
        _ => return Err(unclear()),
    }
    Ok(StatusCode::NO_CONTENT.into_response())
}

#[derive(Deserialize)]
pub struct Text {
    q: String,
}

pub async fn search(State(page): State<Page>, Query(Text { q }): Query<Text>) -> Result<Json<Vec<Found>>, Problem> {
    let server = page.app.settings.get().search_url;
    page.app.search.find(&server, &q).await.map(Json).ok_or_else(|| Problem("Поиск не ответил. Проверьте интернет.".into()))
}

/// Рисунок своей метки.
pub async fn picture(State(page): State<Page>, Path(picture): Path<String>) -> Response {
    let Some(Answer::Picture(Some(image))) = page.app.core.answer(Question::Picture { picture }).await else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let Ok(image) = STANDARD.decode(image) else { return StatusCode::NOT_FOUND.into_response() };
    ([(header::CONTENT_TYPE, "image/webp"), (header::CACHE_CONTROL, "private, max-age=86400")], image).into_response()
}

/// Ошибки самой страницы тоже попадают в журнал.
pub async fn write_journal(Json(note): Json<ScreenNote>) -> StatusCode {
    let short = |text: String| text.chars().take(300).collect::<String>();
    journal::error(Part::Screen, "page_error", &short(note.text), &[("where", &short(note.place))]);
    StatusCode::NO_CONTENT
}

#[derive(Deserialize)]
pub struct ScreenNote {
    text: String,
    place: String,
}
