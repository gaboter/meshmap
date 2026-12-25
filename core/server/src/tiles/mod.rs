//! Плитки обычной карты из интернета. Помнит их только браузер.

mod area;

use std::io::Write;
use std::time::Duration;

use flate2::write::GzEncoder;
use flate2::Compression;
use reqwest::{header, Client, StatusCode};
use tokio::sync::Semaphore;

pub use area::{Area, Layer, Tile};

/// Самая тяжёлая городская плитка в разы меньше.
pub const MAX_TILE_BYTES: usize = 8 * 1024 * 1024;
/// Карту раздают бесплатно, поэтому просим без наглости.
const AT_ONCE: usize = 6;
/// Карта OpenStreetMap от VersaTiles, та же, что в телефоне.
const SERVER: &str = "https://tiles.versatiles.org/tiles";

pub struct Tiles {
    client: Client,
    places: Semaphore,
}

/// Плитка для страницы.
pub enum Shown {
    /// Векторные плитки сжаты gzip, картинки как есть.
    Tile(Vec<u8>),
    /// Здесь на карте пусто.
    Empty,
    /// Интернета нет, или источник не ответил.
    Missing,
}

impl Tiles {
    pub fn new() -> Self {
        let client = crate::web::client().timeout(Duration::from_secs(30)).build().expect("настройки клиента верные");
        Self { client, places: Semaphore::new(AT_ONCE) }
    }

    pub async fn show(&self, tile: Tile) -> Shown {
        let Ok(_place) = self.places.acquire().await else { return Shown::Missing };
        self.fetch(tile).await.unwrap_or(Shown::Missing)
    }

    async fn fetch(&self, tile: Tile) -> reqwest::Result<Shown> {
        let Tile { layer, zoom, x, y } = tile;
        let folder = match layer {
            Layer::Osm => "osm",
            Layer::Contours => "contour-vector",
            Layer::Satellite => "satellite-raster",
        };
        let request = self.client.get(format!("{SERVER}/{folder}/{zoom}/{x}/{y}")).header(header::ACCEPT_ENCODING, "gzip");
        let answer = request.send().await?;
        if matches!(answer.status(), StatusCode::NO_CONTENT | StatusCode::NOT_FOUND) {
            return Ok(Shown::Empty);
        }
        let answer = answer.error_for_status()?;
        let packed = answer.headers().get(header::CONTENT_ENCODING).is_some_and(|value| value == "gzip");
        if answer.content_length().is_some_and(|size| size > MAX_TILE_BYTES as u64) {
            return Ok(Shown::Missing);
        }
        let data = answer.bytes().await?.to_vec();
        Ok(match layer {
            _ if data.is_empty() => Shown::Empty,
            Layer::Osm | Layer::Contours if !packed => Shown::Tile(gzip(&data)),
            _ => Shown::Tile(data),
        })
    }
}

fn gzip(data: &[u8]) -> Vec<u8> {
    let mut out = GzEncoder::new(Vec::new(), Compression::default());
    out.write_all(data).and_then(|()| out.finish()).expect("запись в память не ошибается")
}
