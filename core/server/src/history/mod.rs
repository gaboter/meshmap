//! История движений: всё, что сервер получил, пока был запущен.
//!
//! Пишет в базу [`Recorder`] из потока ядра, читает страница через [`History`].

mod day;
mod recorder;

use std::path::Path;
use std::sync::Mutex;

use meshmap_engine::{standard_vitals, PaintType, VitalsSnapshot};
use meshmap_proto::{Paint, PlayerId};
use rusqlite::{params, Connection, OptionalExtension, Result};

use day::Track;

pub use day::Day;
pub use recorder::Recorder;

const DAY_MS: i64 = 24 * 3600 * 1000;

/// Точки лежат по времени: день любой длины читается подряд, без поиска по всей базе.
/// В `heading` лежит курс: столбец назвали раньше, чем взгляд перестали передавать.
const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS players (
    game INTEGER NOT NULL, player INTEGER NOT NULL, callsign TEXT NOT NULL, paint TEXT,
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
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS looks (
    game INTEGER NOT NULL, player INTEGER NOT NULL, vitals INTEGER NOT NULL,
    title TEXT NOT NULL, sign INTEGER NOT NULL, paint TEXT NOT NULL,
    PRIMARY KEY (game, player, vitals)
) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS paces (
    game INTEGER NOT NULL, since INTEGER NOT NULL, fresh INTEGER NOT NULL,
    PRIMARY KEY (game, since)
) WITHOUT ROWID;";

/// Одна точка в том виде, в каком лежит в базе: градусы ×10⁷, сантиметры в секунду, дециметры.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Point {
    pub at: i64,
    pub lat: i32,
    pub lon: i32,
    /// Куда человек шёл, градусы от севера.
    pub course: Option<i16>,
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
    // В базах, начатых до своих цветов, такого столбца нет.
    if !base.prepare("SELECT 1 FROM pragma_table_info('players') WHERE name = 'paint'")?.exists([])? {
        base.execute_batch("ALTER TABLE players ADD COLUMN paint TEXT")?;
    }
    Ok(base)
}

fn paint_to_text(paint: PaintType) -> String {
    serde_json::to_string(&paint).expect("числа всегда становятся JSON")
}

fn paint_from_text(text: &str) -> Option<PaintType> {
    serde_json::from_str(text).ok()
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
        let mut paces = base.prepare("SELECT since, fresh FROM paces WHERE game = ?1 AND since < ?2 ORDER BY since")?;
        let paces = paces.query_map([game, to], |row| Ok((row.get(0)?, row.get(1)?)))?.collect::<Result<_>>()?;
        let mut day = Day::new(from, paces);

        let mut players = base.prepare("SELECT player, callsign, paint FROM players WHERE game = ?1")?;
        let mut looks = base.prepare("SELECT vitals, title, sign, paint FROM looks WHERE game = ?1 AND player = ?2")?;
        let mut before = base.prepare(
            "SELECT since, vitals FROM vitals WHERE game = ?1 AND player = ?2 AND since < ?3 ORDER BY since DESC LIMIT 1",
        )?;
        let mut during = base.prepare(
            "SELECT since, vitals FROM vitals WHERE game = ?1 AND player = ?2 AND since >= ?3 AND since < ?4 ORDER BY since",
        )?;
        let pair = |row: &rusqlite::Row| Ok((row.get(0)?, row.get(1)?));
        for player in players.query_map([game], |row| Ok((row.get::<_, u32>(0)?, row.get::<_, String>(1)?, row.get::<_, Option<String>>(2)?)))? {
            let (player, callsign, paint) = player?;
            let mut vitals: Vec<(i64, u16)> = before.query_row(params![game, player, from], pair).optional()?.into_iter().collect();
            vitals.extend(during.query_map(params![game, player, from, to], pair)?.collect::<Result<Vec<_>>>()?);
            let mut known = looks
                .query_map([game, i64::from(player)], |row| {
                    let paint = paint_from_text(&row.get::<_, String>(3)?).unwrap_or(PaintType::Ready { number: 0 });
                    Ok(VitalsSnapshot { id: row.get(0)?, title: row.get(1)?, sign: row.get(2)?, paint })
                })?
                .collect::<Result<Vec<_>>>()?;
            // Вид стандартных состояний до своих кнопок не записывался.
            known.extend(standard_vitals().filter(|standard| known.iter().all(|look| look.id != standard.id)).collect::<Vec<_>>());
            known.retain(|look| vitals.iter().any(|(_, id)| *id == look.id));
            // Кто цвет не назвал, получает его по своему номеру. Так же считает ядро.
            let color = paint.as_deref().and_then(paint_from_text).unwrap_or(Paint::of(PlayerId(player)).into());
            day.add_player(player, Track { callsign, color, vitals, looks: known, points: Vec::new() });
        }

        let mut points = base.prepare(
            "SELECT player, at, lat, lon, heading, speed, accuracy FROM points WHERE game = ?1 AND at >= ?2 AND at < ?3 ORDER BY at",
        )?;
        let mut rows = points.query(params![game, from, to])?;
        while let Some(row) = rows.next()? {
            let (at, lat, lon) = (row.get(1)?, row.get(2)?, row.get(3)?);
            day.add_point(row.get(0)?, Point { at, lat, lon, course: row.get(4)?, speed: row.get(5)?, accuracy: row.get(6)? });
        }
        Ok(day)
    }
}
