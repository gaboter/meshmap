use std::io::Write;
use std::time::Duration;

use flate2::write::GzEncoder;
use flate2::Compression;
use reqwest::{header, Client, StatusCode};

use super::{Layer, Tile};

/// Самая тяжёлая городская плитка в разы меньше.
pub const MAX_TILE_BYTES: usize = 8 * 1024 * 1024;
const PAUSE_IF_ASKED: Duration = Duration::from_secs(30);
const LONGEST_PAUSE: Duration = Duration::from_secs(600);

/// Карта OpenStreetMap от VersaTiles, та же, что в телефоне.
const SERVER: &str = "https://tiles.versatiles.org/tiles";

pub enum Fetched {
    Tile(Vec<u8>),
    Empty,
    /// Источник попросил подождать.
    Busy(Duration),
    Failed(String),
}

pub struct Source {
    client: Client,
}

impl Source {
    pub fn new() -> Self {
        let client = crate::web::client().timeout(Duration::from_secs(30)).build().expect("настройки клиента верные");
        Self { client }
    }

    pub async fn fetch(&self, tile: Tile) -> Fetched {
        self.try_fetch(tile).await.unwrap_or_else(|error| Fetched::Failed(crate::web::explain(error)))
    }

    async fn try_fetch(&self, tile: Tile) -> reqwest::Result<Fetched> {
        let Tile { layer, zoom, x, y } = tile;
        let folder = match layer {
            Layer::Osm => "osm",
            Layer::Contours => "contour-vector",
            Layer::Satellite => "satellite-raster",
        };
        let request = self.client.get(format!("{SERVER}/{folder}/{zoom}/{x}/{y}")).header(header::ACCEPT_ENCODING, "gzip");
        let answer = request.send().await?;
        match answer.status() {
            StatusCode::NO_CONTENT | StatusCode::NOT_FOUND => return Ok(Fetched::Empty),
            StatusCode::TOO_MANY_REQUESTS | StatusCode::SERVICE_UNAVAILABLE => {
                let asked = answer.headers().get(header::RETRY_AFTER).and_then(|value| value.to_str().ok()?.parse().ok());
                return Ok(Fetched::Busy(asked.map_or(PAUSE_IF_ASKED, Duration::from_secs).min(LONGEST_PAUSE)));
            }
            _ => {}
        }
        let answer = answer.error_for_status()?;
        let packed = answer.headers().get(header::CONTENT_ENCODING).is_some_and(|value| value == "gzip");
        if answer.content_length().is_some_and(|size| size > MAX_TILE_BYTES as u64) {
            return Ok(Fetched::Failed("слишком большая плитка".into()));
        }
        let data = answer.bytes().await?.to_vec();
        Ok(match (data.is_empty(), layer) {
            (true, _) => Fetched::Empty,
            (false, Layer::Satellite) => Fetched::Tile(data),
            (false, _) => Fetched::Tile(if packed { data } else { gzip(&data) }),
        })
    }
}

fn gzip(data: &[u8]) -> Vec<u8> {
    let mut out = GzEncoder::new(Vec::new(), Compression::default());
    out.write_all(data).and_then(|()| out.finish()).expect("запись в память не ошибается")
}
