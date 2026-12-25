use std::sync::{Arc, Mutex};
use std::time::Duration;

use rusqlite::Result;
use serde::Serialize;
use tokio::sync::{watch, Notify};
use tokio::time::sleep;

use super::source::{Fetched, Source};
use super::store::{Region, Store};
use super::{store_failed, Area, Tile};
use crate::journal::{self, Part};

/// Карту раздают бесплатно, поэтому область ограничена, а качаем в две руки и с паузами.
const MAX_TILES: u64 = 3_000;
const AT_ONCE: usize = 2;
const PAUSE: Duration = Duration::from_millis(30);
const NO_INTERNET_PAUSE: Duration = Duration::from_secs(5);
/// Средний вес плитки, пока не скачано достаточно своих.
const TILE_BYTES: u64 = 30_000;
const TRIM_EVERY: Duration = Duration::from_secs(600);

/// Сохранённые области и та, которая скачивается сейчас.
pub struct Regions {
    store: Arc<Store>,
    source: Arc<Source>,
    progress: Mutex<Option<Progress>>,
    wake: Notify,
    changes: watch::Sender<()>,
}

#[derive(Debug, Clone, Copy)]
struct Progress {
    region: i64,
    done: u64,
    total: u64,
    bytes: u64,
    /// Оценка, пока своих плиток мало.
    guess: u64,
    waiting: bool,
}

#[derive(Debug, Serialize)]
pub struct Estimate {
    pub bytes: u64,
    /// Область слишком большая.
    pub too_big: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OfflineView {
    pub regions: Vec<RegionView>,
    pub save_viewed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RegionView {
    id: i64,
    name: String,
    area: Area,
    saved_at: Option<i64>,
    bytes: u64,
    /// Доля скачанного от 0 до 1. `None`: область уже готова или ждёт очереди.
    progress: Option<f64>,
    /// Нет интернета или источник просит подождать.
    waiting: bool,
}

impl Regions {
    pub(super) fn start(store: Arc<Store>, source: Arc<Source>) -> Result<Arc<Self>> {
        store.regions()?;
        let regions =
            Arc::new(Self { store, source, progress: Mutex::default(), wake: Notify::new(), changes: watch::channel(()).0 });
        tokio::spawn(regions.clone().download_all());
        tokio::spawn(regions.clone().keep_trim());
        Ok(regions)
    }

    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    pub fn estimate(&self, area: &Area) -> Estimate {
        let tiles = area.count_osm();
        Estimate { bytes: tiles * TILE_BYTES, too_big: tiles > MAX_TILES }
    }

    /// `false`: область слишком большая или рамка вывернута.
    pub fn add(&self, name: &str, area: Area) -> Result<bool> {
        if !area.is_valid() || self.estimate(&area).too_big {
            return Ok(false);
        }
        self.store.add_region(name, area)?;
        journal::info(Part::Maps, "region_added", "Начали скачивать область", &[("tiles", &area.count_osm())]);
        self.wake.notify_one();
        self.changes.send_replace(());
        Ok(true)
    }

    pub fn delete(&self, id: i64) -> Result<()> {
        self.store.delete_region(id)?;
        self.changes.send_replace(());
        Ok(())
    }

    pub fn view(&self, save_viewed: bool) -> OfflineView {
        let regions = self.store.regions().unwrap_or_else(|error| {
            store_failed(&error);
            Vec::new()
        });
        let progress = *self.progress.lock().unwrap();
        let view = |region: Region| {
            let now = progress.filter(|progress| progress.region == region.id && region.saved_at.is_none());
            let bytes = now.map_or(region.bytes, |now| now.expected_bytes());
            RegionView {
                id: region.id,
                name: region.name,
                area: region.area,
                saved_at: region.saved_at,
                bytes: if region.saved_at.is_none() && now.is_none() { self.estimate(&region.area).bytes } else { bytes },
                progress: now.map(|now| now.done as f64 / now.total.max(1) as f64),
                waiting: now.is_some_and(|now| now.waiting),
            }
        };
        OfflineView { regions: regions.into_iter().map(view).collect(), save_viewed }
    }

    /// Скачивает недокачанное по очереди, самое старое первым. Переживает перезапуск программы.
    async fn download_all(self: Arc<Self>) {
        loop {
            match self.store.regions().map(|regions| regions.into_iter().rev().find(|region| region.saved_at.is_none())) {
                Ok(Some(region)) => self.download(&region).await,
                Ok(None) => self.wake.notified().await,
                Err(error) => {
                    store_failed(&error);
                    sleep(NO_INTERNET_PAUSE).await;
                }
            }
        }
    }

    async fn download(&self, region: &Region) {
        let tiles: Vec<Tile> = region.area.tiles().collect();
        *self.progress.lock().unwrap() =
            Some(Progress { region: region.id, done: 0, total: tiles.len() as u64, bytes: 0, guess: self.estimate(&region.area).bytes, waiting: false });
        let queue = Mutex::new(tiles.into_iter());
        let hands: Vec<_> = (0..AT_ONCE).map(|_| self.download_from(&queue, region.id)).collect();
        futures_util::future::join_all(hands).await;

        let finished = self.progress.lock().unwrap().take();
        // Пока качали, область могли удалить.
        let wanted = self.exists(region.id);
        let saved = match finished {
            Some(progress) if wanted && progress.done == progress.total => self.store.finish_region(region.id, progress.bytes),
            _ => Ok(()),
        };
        if let Err(error) = saved {
            store_failed(&error);
        }
        self.changes.send_replace(());
    }

    async fn download_from(&self, queue: &Mutex<impl Iterator<Item = Tile>>, region: i64) {
        loop {
            let Some(tile) = queue.lock().unwrap().next() else { return };
            if !self.exists(region) {
                return;
            }
            match self.obtain(tile, region).await {
                Ok(bytes) => self.advance(|progress| {
                    progress.done += 1;
                    progress.bytes += bytes;
                }),
                Err(error) => {
                    store_failed(&error);
                    return sleep(NO_INTERNET_PAUSE).await;
                }
            }
        }
    }

    /// Берёт плитку из базы или из интернета и ждёт его, сколько понадобится.
    async fn obtain(&self, tile: Tile, region: i64) -> Result<u64> {
        if let Some(size) = self.store.claim(tile)? {
            return Ok(size);
        }
        loop {
            let pause = match self.source.fetch(tile).await {
                Fetched::Tile(data) => {
                    self.store.save(tile, &data, false)?;
                    self.advance(|progress| progress.waiting = false);
                    sleep(PAUSE).await;
                    return Ok(data.len() as u64);
                }
                Fetched::Empty => {
                    self.store.save(tile, &[], false)?;
                    return Ok(0);
                }
                Fetched::Busy(pause) => {
                    journal::warn(Part::Maps, "source_busy", "Источник карты просит подождать", &[("seconds", &pause.as_secs())]);
                    pause
                }
                Fetched::Failed(why) => {
                    journal::warn(Part::Maps, "tile_failed", "Плитка не скачалась", &[("why", &why)]);
                    NO_INTERNET_PAUSE
                }
            };
            self.advance(|progress| progress.waiting = true);
            sleep(pause).await;
            if !self.exists(region) {
                return Ok(0);
            }
        }
    }

    fn exists(&self, id: i64) -> bool {
        self.store.regions().is_ok_and(|regions| regions.iter().any(|region| region.id == id))
    }

    fn advance(&self, step: impl FnOnce(&mut Progress)) {
        if let Some(progress) = self.progress.lock().unwrap().as_mut() {
            step(progress);
        }
        self.changes.send_replace(());
    }

    async fn keep_trim(self: Arc<Self>) {
        loop {
            if let Err(error) = self.store.trim_viewed() {
                store_failed(&error);
            }
            sleep(TRIM_EVERY).await;
        }
    }
}

impl Progress {
    /// Пока скачано мало, своё среднее ещё ничего не значит.
    fn expected_bytes(&self) -> u64 {
        if self.done * 10 < self.total { self.guess } else { self.bytes * self.total / self.done.max(1) }
    }
}
