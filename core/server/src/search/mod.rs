//! Поиск места по названию или координатам.

mod coordinates;

use std::time::Duration;

use reqwest::{Client, Url};
use serde::{Deserialize, Serialize};
use tokio::sync::Mutex;
use tokio::time::{sleep_until, Instant};

use crate::journal::{self, Part};
use crate::tiles::Area;
use crate::web;

/// Правила Nominatim разрешают не больше одного запроса в секунду.
const PAUSE: Duration = Duration::from_millis(1_100);
const MAX_QUERY: usize = 200;

pub struct Search {
    client: Client,
    next: Mutex<Instant>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Found {
    pub title: String,
    pub note: Option<String>,
    pub lat: f64,
    pub lon: f64,
    pub bounds: Option<Area>,
}

#[derive(Deserialize)]
struct Answer {
    lat: String,
    lon: String,
    name: Option<String>,
    display_name: String,
    /// Юг, север, запад, восток.
    boundingbox: Vec<String>,
    #[serde(default)]
    address: serde_json::Map<String, serde_json::Value>,
}

impl Search {
    pub fn new() -> Self {
        let client = web::client().timeout(Duration::from_secs(15)).build().expect("настройки клиента верные");
        Self { client, next: Mutex::new(Instant::now()) }
    }

    /// Координаты разбирает сам, остальное спрашивает у сервера. `None`: сервер не ответил.
    pub async fn find(&self, server: &str, query: &str) -> Option<Vec<Found>> {
        let query: String = query.trim().chars().take(MAX_QUERY).collect();
        if let Some((lat, lon)) = coordinates::parse(&query) {
            return Some(vec![Found { title: query, note: None, lat, lon, bounds: None }]);
        }
        if query.is_empty() {
            return Some(Vec::new());
        }
        let mut next = self.next.lock().await;
        sleep_until(*next).await;
        let answer = self.ask(server, &query).await;
        *next = Instant::now() + PAUSE;
        answer.inspect_err(|why| journal::warn(Part::Maps, "search_failed", "Поиск мест не ответил", &[("why", why)])).ok()
    }

    async fn ask(&self, server: &str, query: &str) -> Result<Vec<Found>, String> {
        let known = [("format", "jsonv2"), ("addressdetails", "1"), ("limit", "10"), ("accept-language", "ru"), ("q", query)];
        let address = Url::parse_with_params(server, known).map_err(|error| error.to_string())?;
        let answer = self.client.get(address).send().await.and_then(|answer| answer.error_for_status()).map_err(web::explain)?;
        let answers: Vec<Answer> = serde_json::from_slice(&answer.bytes().await.map_err(web::explain)?).map_err(|error| error.to_string())?;
        Ok(answers.into_iter().filter_map(read).collect())
    }
}

fn read(answer: Answer) -> Option<Found> {
    let short = || answer.display_name.split(',').next().unwrap_or_default().to_owned();
    let title = answer.name.filter(|name| !name.trim().is_empty()).unwrap_or_else(short);
    let region = ["state", "county", "country"].iter().find_map(|kind| answer.address.get(*kind)?.as_str());
    let note = region.filter(|region| *region != title).map(str::to_owned);
    let sides: Vec<f64> = answer.boundingbox.iter().filter_map(|side| side.parse().ok()).collect();
    let bounds = match sides[..] {
        [south, north, west, east] => Some(Area { south, west, north, east }),
        _ => None,
    };
    Some(Found { title, note, lat: answer.lat.parse().ok()?, lon: answer.lon.parse().ok()?, bounds })
}
