use std::path::Path;
use std::sync::Mutex;

use rusqlite::{params, Connection, OptionalExtension, Result};

use super::{Area, Layer, Tile};
use crate::clock::unix_ms;

/// Больше просмотренного не храним, старое уступает место новому.
const VIEWED_LIMIT: i64 = 500 * 1024 * 1024;

/// Та же база, что в телефоне. `viewed`: плитку сохранил просмотр, а не область.
const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS tiles (
    layer INTEGER NOT NULL, zoom INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL,
    data BLOB NOT NULL, saved_at INTEGER NOT NULL, viewed INTEGER NOT NULL,
    PRIMARY KEY (layer, zoom, x, y)
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS viewed_tiles ON tiles (saved_at) WHERE viewed;
CREATE TABLE IF NOT EXISTS regions (
    id INTEGER PRIMARY KEY, name TEXT NOT NULL,
    south REAL NOT NULL, west REAL NOT NULL, north REAL NOT NULL, east REAL NOT NULL,
    started_at INTEGER NOT NULL, saved_at INTEGER, bytes INTEGER NOT NULL DEFAULT 0
);";

pub struct Store(Mutex<Connection>);

#[derive(Debug, Clone, PartialEq)]
pub struct Region {
    pub id: i64,
    pub name: String,
    pub area: Area,
    /// `None`: ещё не докачана.
    pub saved_at: Option<i64>,
    pub bytes: u64,
}

impl Store {
    pub fn open(path: &Path) -> Result<Self> {
        let base = Connection::open(path)?;
        base.pragma_update(None, "journal_mode", "WAL")?;
        base.pragma_update(None, "synchronous", "NORMAL")?;
        base.execute_batch(SCHEMA)?;
        Ok(Self(Mutex::new(base)))
    }

    /// Пустые данные: на этом месте карты ничего нет.
    pub fn read(&self, tile: Tile) -> Result<Option<Vec<u8>>> {
        let base = self.0.lock().unwrap();
        let mut found = base.prepare_cached("SELECT data FROM tiles WHERE layer = ?1 AND zoom = ?2 AND x = ?3 AND y = ?4")?;
        found.query_row(params![number(tile.layer), tile.zoom, tile.x, tile.y], |row| row.get(0)).optional()
    }

    pub fn save(&self, tile: Tile, data: &[u8], viewed: bool) -> Result<()> {
        let base = self.0.lock().unwrap();
        let place = params![number(tile.layer), tile.zoom, tile.x, tile.y, data, unix_ms() as i64, viewed];
        base.prepare_cached("INSERT OR REPLACE INTO tiles VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)")?.execute(place)?;
        Ok(())
    }

    /// Закрепляет за областью плитку, которая уже есть. Возвращает её размер.
    pub fn claim(&self, tile: Tile) -> Result<Option<u64>> {
        let base = self.0.lock().unwrap();
        let mut claimed = base.prepare_cached(
            "UPDATE tiles SET viewed = 0 WHERE layer = ?1 AND zoom = ?2 AND x = ?3 AND y = ?4 RETURNING length(data)",
        )?;
        claimed.query_row(params![number(tile.layer), tile.zoom, tile.x, tile.y], |row| row.get::<_, i64>(0).map(|size| size as u64)).optional()
    }

    /// Убирает самое старое из просмотренного, если его стало слишком много.
    pub fn trim_viewed(&self) -> Result<()> {
        let base = self.0.lock().unwrap();
        let mut extra: i64 = base.query_row("SELECT COALESCE(SUM(length(data)), 0) FROM tiles WHERE viewed", [], |row| row.get(0))?;
        extra -= VIEWED_LIMIT;
        while extra > 0 {
            let removed: Vec<i64> = base
                .prepare_cached(
                    "DELETE FROM tiles WHERE (layer, zoom, x, y) IN
                     (SELECT layer, zoom, x, y FROM tiles WHERE viewed ORDER BY saved_at LIMIT 500) RETURNING length(data)",
                )?
                .query_map([], |row| row.get(0))?
                .collect::<Result<_>>()?;
            if removed.is_empty() {
                break;
            }
            extra -= removed.iter().sum::<i64>();
        }
        Ok(())
    }

    pub fn regions(&self) -> Result<Vec<Region>> {
        let base = self.0.lock().unwrap();
        let mut regions = base.prepare("SELECT id, name, south, west, north, east, saved_at, bytes FROM regions ORDER BY started_at DESC")?;
        let regions = regions.query_map([], |row| {
            Ok(Region {
                id: row.get(0)?,
                name: row.get(1)?,
                area: Area { south: row.get(2)?, west: row.get(3)?, north: row.get(4)?, east: row.get(5)? },
                saved_at: row.get(6)?,
                bytes: row.get::<_, i64>(7)? as u64,
            })
        })?;
        regions.collect()
    }

    pub fn add_region(&self, name: &str, area: Area) -> Result<i64> {
        let base = self.0.lock().unwrap();
        base.execute(
            "INSERT INTO regions (name, south, west, north, east, started_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![name, area.south, area.west, area.north, area.east, unix_ms() as i64],
        )?;
        Ok(base.last_insert_rowid())
    }

    pub fn finish_region(&self, id: i64, bytes: u64) -> Result<()> {
        let base = self.0.lock().unwrap();
        base.execute("UPDATE regions SET saved_at = ?2, bytes = ?3 WHERE id = ?1", params![id, unix_ms() as i64, bytes as i64])?;
        Ok(())
    }

    /// Убирает область и те её плитки, которые не нужны остальным.
    pub fn delete_region(&self, id: i64) -> Result<()> {
        let regions = self.regions()?;
        let Some(region) = regions.iter().find(|region| region.id == id) else { return Ok(()) };
        let others: Vec<Area> = regions.iter().filter(|other| other.id != id).map(|other| other.area).collect();
        let mut base = self.0.lock().unwrap();
        let work = base.transaction()?;
        for tile in region.area.tiles().filter(|tile| !others.iter().any(|other| other.contains(*tile))) {
            work.prepare_cached("DELETE FROM tiles WHERE layer = ?1 AND zoom = ?2 AND x = ?3 AND y = ?4")?
                .execute(params![number(tile.layer), tile.zoom, tile.x, tile.y])?;
        }
        work.execute("DELETE FROM regions WHERE id = ?1", [id])?;
        work.commit()
    }
}

fn number(layer: Layer) -> u8 {
    match layer {
        Layer::Osm => 0,
        Layer::Contours => 1,
        Layer::Satellite => 2,
    }
}
