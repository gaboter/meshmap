//! История движений: всё, что сервер получил, пока был запущен.
//!
//! Пишет в базу [`Recorder`] из потока ядра, читает страница через [`History`].

mod day;
mod recorder;

use std::path::Path;
use std::sync::Mutex;

use rusqlite::{params, Connection, OptionalExtension, Result};

pub use day::Day;
pub use recorder::Recorder;

const DAY_MS: i64 = 24 * 3600 * 1000;

/// Точки лежат по времени: день любой длины читается подряд, без поиска по всей базе.
const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS players (
    game INTEGER NOT NULL, player INTEGER NOT NULL, callsign TEXT NOT NULL,
    PRIMARY KEY (game, player)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS points (
    game INTEGER NOT NULL, at INTEGER NOT NULL, player INTEGER NOT NULL,
    lat INTEGER NOT NULL, lon INTEGER NOT NULL,
    heading INTEGER, speed INTEGER NOT NULL, accuracy INTEGER NOT NULL,
    PRIMARY KEY (game, at, player)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS vitals (
    game INTEGER NOT NULL, player INTEGER NOT NULL, since INTEGER NOT NULL, vitals INTEGER NOT NULL,
    PRIMARY KEY (game, player, since)
) WITHOUT ROWID;";

/// Одна точка в том виде, в каком лежит в базе: градусы ×10⁷, сантиметры в секунду, дециметры.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Point {
    pub at: i64,
    pub lat: i32,
    pub lon: i32,
    pub heading: Option<i16>,
    pub speed: u16,
    pub accuracy: u16,
}

pub struct History(Mutex<Connection>);

fn connect(path: &Path) -> Result<Connection> {
    let base = Connection::open(path)?;
    base.busy_timeout(std::time::Duration::from_secs(5))?;
    base.pragma_update(None, "journal_mode", "WAL")?;
    base.pragma_update(None, "synchronous", "NORMAL")?;
    base.execute_batch(SCHEMA)?;
    // В базах, начатых до цветов, такого столбца нет.
    if !base.prepare("SELECT 1 FROM pragma_table_info('players') WHERE name = 'color'")?.exists([])? {
        base.execute_batch("ALTER TABLE players ADD COLUMN color INTEGER")?;
    }
    Ok(base)
}

impl History {
    pub fn open(path: &Path) -> Result<Self> {
        Ok(Self(Mutex::new(connect(path)?)))
    }

    /// Начала дней, за которые есть точки. `shift`: сдвиг местного времени от UTC, мс.
    pub fn days(&self, game: i64, shift: i64) -> Result<Vec<i64>> {
        let base = self.0.lock().unwrap();
        let mut first_after = base.prepare("SELECT MIN(at) FROM points WHERE game = ?1 AND at >= ?2")?;
        let mut days = Vec::new();
        let mut from = 0;
        while let Some(at) = first_after.query_row(params![game, from], |row| row.get::<_, Option<i64>>(0))? {
            let day = (at + shift).div_euclid(DAY_MS) * DAY_MS - shift;
            days.push(day);
            from = day + DAY_MS;
        }
        Ok(days)
    }

    /// Всё, что было с `from` до `to`.
    pub fn read(&self, game: i64, from: i64, to: i64) -> Result<Day> {
        let base = self.0.lock().unwrap();
        let mut day = Day::new(from);

        let mut points = base.prepare(
            "SELECT player, at, lat, lon, heading, speed, accuracy FROM points WHERE game = ?1 AND at >= ?2 AND at < ?3 ORDER BY at",
        )?;
        let mut rows = points.query(params![game, from, to])?;
        while let Some(row) = rows.next()? {
            let (at, lat, lon) = (row.get(1)?, row.get(2)?, row.get(3)?);
            day.add_point(row.get(0)?, Point { at, lat, lon, heading: row.get(4)?, speed: row.get(5)?, accuracy: row.get(6)? });
        }

        let mut players = base.prepare("SELECT player, callsign, color FROM players WHERE game = ?1")?;
        let mut before = base.prepare(
            "SELECT since, vitals FROM vitals WHERE game = ?1 AND player = ?2 AND since < ?3 ORDER BY since DESC LIMIT 1",
        )?;
        let mut during = base.prepare(
            "SELECT since, vitals FROM vitals WHERE game = ?1 AND player = ?2 AND since >= ?3 AND since < ?4 ORDER BY since",
        )?;
        let pair = |row: &rusqlite::Row| Ok((row.get(0)?, row.get(1)?));
        for player in players.query_map([game], |row| Ok((row.get::<_, u32>(0)?, row.get::<_, String>(1)?, row.get::<_, Option<u8>>(2)?)))? {
            let (player, callsign, color) = player?;
            let mut vitals: Vec<(i64, u8)> = before.query_row(params![game, player, from], pair).optional()?.into_iter().collect();
            vitals.extend(during.query_map(params![game, player, from, to], pair)?.collect::<Result<Vec<_>>>()?);
            // Кто цвет не назвал, получает его по своему номеру. Так же считает ядро.
            day.name(player, callsign, color.unwrap_or(player as u8), vitals);
        }
        Ok(day)
    }
}
