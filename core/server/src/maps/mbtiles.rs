use std::path::Path;

use rusqlite::{Connection, OpenFlags, OptionalExtension};

use super::{NotAMap, Result, TileFile};
use crate::tiles::Area;

fn open(path: &Path) -> rusqlite::Result<Connection> {
    Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX)
}

pub fn describe(path: &Path) -> Result<(TileFile, Option<String>)> {
    let broken = |_| NotAMap::new("Файл MBTiles испорчен.");
    let base = open(path).map_err(broken)?;
    let value = |name: &str| {
        base.query_row("SELECT value FROM metadata WHERE name = ?1", [name], |row| row.get::<_, String>(0)).optional().map_err(broken)
    };
    if !matches!(value("format")?.as_deref(), None | Some("png" | "jpg" | "jpeg" | "webp")) {
        return Err(NotAMap::new("В этом MBTiles векторная карта, а нужна карта из картинок."));
    }
    let (min_zoom, max_zoom) = base
        .query_row("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", [], |row| Ok((row.get(0)?, row.get(1)?)))
        .map_err(|_| NotAMap::new("В файле MBTiles нет плиток."))?;
    let bounds = value("bounds")?.and_then(|text| {
        let sides: Vec<f64> = text.split(',').filter_map(|side| side.trim().parse().ok()).collect();
        let [west, south, east, north] = sides[..] else { return None };
        Some(Area { south, west, north, east }).filter(Area::is_valid)
    });
    Ok((TileFile { min_zoom, max_zoom, bounds }, value("name")?))
}

/// В MBTiles строки плиток идут снизу вверх.
pub fn tile(path: &Path, zoom: u8, x: u32, y: u32) -> Option<Vec<u8>> {
    let row = (1u32.checked_shl(zoom.into())?).checked_sub(1)?.checked_sub(y)?;
    let sql = "SELECT tile_data FROM tiles WHERE zoom_level = ?1 AND tile_column = ?2 AND tile_row = ?3";
    open(path).ok()?.query_row(sql, (zoom, x, row), |found| found.get(0)).ok()
}
