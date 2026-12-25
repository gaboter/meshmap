//! Пишет в базу истории выдуманный вчерашний день большого отряда, чтобы проверить, плавно ли он идёт.
//!
//! ```text
//! cargo run -p meshmap-server --example history_day -- <папка данных>/history.db <номер игры> [игроков]
//! ```

use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use meshmap_crypto::random_bytes;
use meshmap_server::history::History;
use rusqlite::{params, Connection};

const PLACE: (f64, f64) = (61.52, 30.20);
const HOUR_MS: i64 = 3_600_000;
const STEP_MS: i64 = 4_000;
const METERS_IN_DEGREE: f64 = 111_320.0;

fn main() -> rusqlite::Result<()> {
    let mut arguments = std::env::args().skip(1);
    let path = arguments.next().expect("путь к history.db");
    let game: i64 = arguments.next().and_then(|game| game.parse().ok()).expect("номер игры");
    let players: u32 = arguments.next().map_or(100, |count| count.parse().expect("сколько игроков"));
    drop(History::open(Path::new(&path))?);
    let mut base = Connection::open(path)?;
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as i64;
    // Двенадцать часов, которые закончились сутки назад.
    let (from, to) = (now - 36 * HOUR_MS, now - 24 * HOUR_MS);

    let all = base.transaction()?;
    let mut count = 0;
    for player in 1..=players {
        all.execute("INSERT OR REPLACE INTO players (game, player, callsign, color) VALUES (?1, ?2, ?3, ?2 % 256)", params![game, player, format!("Боец {player}")])?;
        let (mut lat, mut lon) = (PLACE.0 + (random() - 0.5) * 0.03, PLACE.1 + (random() - 0.5) * 0.06);
        let (mut heading, mut vitals, mut silent_until) = (random() * 360.0, 0, 0);
        let mut at = from + (random() * 60_000.0) as i64;
        while at < to {
            // Раз в час или два связь пропадает минут на десять, а состояние меняется примерно раз в час.
            if random() < 1.0 / 1_300.0 {
                silent_until = at + (random() * 20.0 * 60_000.0) as i64;
            }
            if random() < 1.0 / 900.0 {
                vitals = (vitals + 1) % 3;
                all.execute("INSERT OR REPLACE INTO vitals VALUES (?1, ?2, ?3, ?4)", params![game, player, at, vitals])?;
            }
            heading = (heading + (random() - 0.5) * 40.0).rem_euclid(360.0);
            let meters = if vitals == 2 { 0.0 } else { 1.2 * STEP_MS as f64 / 1_000.0 };
            // Далеко от места игры никто не уходит.
            let home = (PLACE.1 - lon).atan2(PLACE.0 - lat).to_degrees();
            if (lat - PLACE.0).abs() > 0.02 || (lon - PLACE.1).abs() > 0.04 {
                heading = home.rem_euclid(360.0);
            }
            let (sin, cos) = heading.to_radians().sin_cos();
            lat += meters * cos / METERS_IN_DEGREE;
            lon += meters * sin / (METERS_IN_DEGREE * lat.to_radians().cos());
            if at >= silent_until {
                all.execute(
                    "INSERT OR REPLACE INTO points VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 50)",
                    params![game, at, player, (lat * 1e7) as i32, (lon * 1e7) as i32, heading as i16, (meters * 25.0) as u16],
                )?;
                count += 1;
            }
            at += STEP_MS;
        }
    }
    all.commit()?;
    println!("Игроков: {players}, точек: {count}.");
    Ok(())
}

fn random() -> f64 {
    f64::from(u32::from_le_bytes(random_bytes())) / f64::from(u32::MAX)
}
