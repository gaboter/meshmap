//! Плитки обычной карты: из сохранённых областей, а чего там нет, из интернета.

mod area;
mod regions;
mod source;
mod store;

use std::path::Path;
use std::sync::Arc;

use rusqlite::Result;
use tokio::sync::Semaphore;

pub use area::{Area, Layer, Tile};
pub use regions::{Estimate, OfflineView};
pub use source::MAX_TILE_BYTES;

use crate::journal::{self, Part};
use regions::Regions;
use source::{Fetched, Source};
use store::Store;

/// Карту смотрят глазами, поэтому быстрее, чем скачиваются области, но без наглости.
const VIEWING_AT_ONCE: usize = 6;

pub struct Tiles {
    store: Arc<Store>,
    source: Arc<Source>,
    regions: Arc<Regions>,
    viewing: Semaphore,
}

/// Плитка для страницы.
pub enum Shown {
    /// Векторные плитки сжаты gzip, картинки как есть.
    Tile(Vec<u8>),
    /// Здесь на карте пусто.
    Empty,
    /// Не сохранена, а интернета нет.
    Missing,
}

impl Tiles {
    pub fn open(path: &Path) -> Result<Arc<Self>> {
        let store = Arc::new(Store::open(path)?);
        let source = Arc::new(Source::new());
        let regions = Regions::start(store.clone(), source.clone())?;
        Ok(Arc::new(Self { store, source, regions, viewing: Semaphore::new(VIEWING_AT_ONCE) }))
    }

    pub fn regions(&self) -> &Regions {
        &self.regions
    }

    /// `save`: человек включил «Сохранять просмотренное».
    pub async fn show(&self, tile: Tile, save: bool) -> Shown {
        match self.store.read(tile) {
            Ok(Some(data)) if data.is_empty() => return Shown::Empty,
            Ok(Some(data)) => return Shown::Tile(data),
            Ok(None) => {}
            Err(error) => store_failed(&error),
        }
        let Ok(_place) = self.viewing.acquire().await else { return Shown::Missing };
        let data = match self.source.fetch(tile).await {
            Fetched::Tile(data) => data,
            Fetched::Empty => Vec::new(),
            Fetched::Busy(_) | Fetched::Failed(_) => return Shown::Missing,
        };
        // Спутник не сохраняем: он большой, а источник раздаёт его для просмотра.
        if save && tile.layer != Layer::Satellite {
            if let Err(error) = self.store.save(tile, &data, true) {
                store_failed(&error);
            }
        }
        if data.is_empty() { Shown::Empty } else { Shown::Tile(data) }
    }
}

fn store_failed(error: &rusqlite::Error) {
    journal::error(Part::Maps, "tiles_failed", "База карт не отвечает", &[("why", error)]);
}
