use axum::extract::{Query, State};
use axum::http::StatusCode;
use axum::Json;
use serde::Deserialize;

use super::Page;
use crate::journal::{self, Part};

/// Больше двух суток за раз страница не просит.
const LONGEST_MS: i64 = 48 * 3600 * 1000;

#[derive(Deserialize)]
pub struct Days {
    game: i64,
    /// Сдвиг местного времени от UTC, мс.
    shift: i64,
}

#[derive(Deserialize)]
pub struct Span {
    game: i64,
    from: i64,
    to: i64,
}

pub async fn days(State(page): State<Page>, Query(ask): Query<Days>) -> Result<Json<Vec<i64>>, StatusCode> {
    read(move || page.app.history.days(ask.game, ask.shift)).await.map(Json)
}

pub async fn points(State(page): State<Page>, Query(ask): Query<Span>) -> Result<Vec<u8>, StatusCode> {
    if ask.to < ask.from || ask.to - ask.from > LONGEST_MS {
        return Err(StatusCode::BAD_REQUEST);
    }
    read(move || Ok(page.app.history.read(ask.game, ask.from, ask.to)?.encode())).await
}

async fn read<T: Send + 'static>(work: impl FnOnce() -> rusqlite::Result<T> + Send + 'static) -> Result<T, StatusCode> {
    match tokio::task::spawn_blocking(work).await {
        Ok(Ok(found)) => Ok(found),
        Ok(Err(error)) => {
            journal::error(Part::Server, "history_failed", "История не прочиталась", &[("why", &error)]);
            Err(StatusCode::INTERNAL_SERVER_ERROR)
        }
        Err(_) => Err(StatusCode::INTERNAL_SERVER_ERROR),
    }
}
