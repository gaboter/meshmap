use std::collections::HashMap;
use std::path::Path;

use meshmap_engine::{GameSnapshot, PlayerSnapshot, VitalsType};
use rusqlite::{params, Connection, Result};

use super::connect;
use crate::journal::{self, Part};

/// Сравнивает снимки ядра и дописывает в базу то, чего там ещё нет.
pub struct Recorder {
    base: Connection,
    game: i64,
    known: HashMap<u32, Known>,
}

#[derive(Debug, Default, Clone, PartialEq)]
struct Known {
    callsign: String,
    color: u8,
    place_at: Option<u64>,
    vitals: Option<(u64, u8)>,
}

impl Recorder {
    pub fn open(path: &Path) -> Result<Self> {
        Ok(Self { base: connect(path)?, game: 0, known: HashMap::new() })
    }

    pub fn record(&mut self, game: &GameSnapshot) {
        if game.solo {
            return;
        }
        if self.game != game.id {
            self.game = game.id;
            self.known.clear();
        }
        let news: Vec<_> = game
            .players
            .iter()
            .filter(|player| !player.server)
            .map(|player| (player, Known::from(player)))
            .filter(|(player, now)| self.known.get(&player.id) != Some(now))
            .collect();
        if news.is_empty() {
            return;
        }
        match self.save(&news) {
            Ok(()) => self.known.extend(news.into_iter().map(|(player, now)| (player.id, now))),
            Err(error) => journal::error(Part::Server, "history_not_saved", "История не записалась", &[("why", &error)]),
        }
    }

    fn save(&mut self, news: &[(&PlayerSnapshot, Known)]) -> Result<()> {
        let game = self.game;
        let nobody = Known::default();
        let work = self.base.transaction()?;
        for (player, now) in news {
            let before = self.known.get(&player.id).unwrap_or(&nobody);
            if (&before.callsign, before.color) != (&now.callsign, now.color) || before == &nobody {
                work.prepare_cached("INSERT OR REPLACE INTO players (game, player, callsign, color) VALUES (?1, ?2, ?3, ?4)")?
                    .execute(params![game, player.id, now.callsign, now.color])?;
            }
            if let (Some((since, vitals)), true) = (now.vitals, before.vitals != now.vitals) {
                work.prepare_cached("INSERT OR REPLACE INTO vitals VALUES (?1, ?2, ?3, ?4)")?
                    .execute(params![game, player.id, since as i64, vitals])?;
            }
            if let (Some(at), Some(place), true) = (player.place_at, player.place, before.place_at != now.place_at) {
                let heading = player.heading.map(|heading| heading.rem_euclid(360.0).round() as i16);
                work.prepare_cached("INSERT OR IGNORE INTO points VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)")?.execute(params![
                    game,
                    at as i64,
                    player.id,
                    (place.lat * 1e7).round() as i32,
                    (place.lon * 1e7).round() as i32,
                    heading,
                    (player.speed * 100.0).round() as u16,
                    (player.accuracy * 10.0).round() as u16,
                ])?;
            }
        }
        work.commit()
    }
}

impl From<&PlayerSnapshot> for Known {
    fn from(player: &PlayerSnapshot) -> Self {
        let vitals = match player.vitals {
            VitalsType::Alive => 0,
            VitalsType::Wounded => 1,
            VitalsType::Dead => 2,
        };
        Self {
            callsign: player.callsign.clone().unwrap_or_default(),
            color: player.color,
            place_at: player.place_at,
            vitals: player.vitals_since.map(|since| (since, vitals)),
        }
    }
}

#[cfg(test)]
mod tests {
    use meshmap_engine::Place;

    use super::super::History;
    use super::*;

    const HOUR: u64 = 3_600_000;
    const DAY: u64 = 24 * HOUR;

    fn player(at: u64, lat: f64, vitals: VitalsType, since: u64) -> PlayerSnapshot {
        PlayerSnapshot {
            id: 7,
            callsign: Some("Док".into()),
            color: 0,
            server: false,
            vitals,
            vitals_since: Some(since),
            place: Some(Place { lat, lon: 30.0 }),
            heading: None,
            speed: 1.25,
            accuracy: 5.0,
            place_at: Some(at),
            last_heard: at,
            link: None,
            trail_on: false,
            trail: vec![],
        }
    }

    fn game(player: PlayerSnapshot) -> GameSnapshot {
        GameSnapshot {
            id: 1,
            name: "Отряд".into(),
            solo: false,
            code: String::new(),
            link: None,
            server: None,
            me: 1,
            captain: None,
            locked_out: false,
            trails_on: false,
            my_trail_on: false,
            players: vec![player],
            markers: vec![],
            offers: vec![],
        }
    }

    #[test]
    fn every_new_point_and_change_is_kept_once() {
        let folder = std::env::temp_dir().join(format!("meshmap-history-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let path = folder.join("history.db");
        let mut recorder = Recorder::open(&path).unwrap();
        let start = 20_000 * DAY + 10 * HOUR;
        for (at, vitals, since) in [
            (start, VitalsType::Alive, start),
            (start, VitalsType::Alive, start),
            (start + 5_000, VitalsType::Alive, start),
            // Место прежнее, изменилось только состояние.
            (start + 5_000, VitalsType::Wounded, start + 6_000),
            (start + DAY, VitalsType::Wounded, start + 6_000),
        ] {
            recorder.record(&game(player(at, 60.0 + at as f64 / 1e15, vitals, since)));
        }

        let history = History::open(&path).unwrap();
        let days = history.days(1, 0).unwrap();
        assert_eq!(days, [20_000 * DAY as i64, 20_001 * DAY as i64]);

        let first = history.read(1, days[0], days[1]).unwrap();
        assert_eq!(first.points(7).iter().map(|point| point.at as u64 - start).collect::<Vec<_>>(), [0, 5_000]);
        assert_eq!(first.points(7)[0].speed, 125);
        assert_eq!(first.vitals(7), [(start as i64, 0), (start as i64 + 6_000, 1)]);

        // Во второй день игрок входит уже раненым.
        let second = history.read(1, days[1], days[1] + DAY as i64).unwrap();
        assert_eq!((second.points(7).len(), second.vitals(7)), (1, &[(start as i64 + 6_000, 1)][..]));

        drop((recorder, history));
        std::fs::remove_dir_all(folder).unwrap();
    }

    #[test]
    fn new_color_is_remembered_and_the_old_base_still_opens() {
        let folder = std::env::temp_dir().join(format!("meshmap-colors-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let path = folder.join("history.db");
        let old = Connection::open(&path).unwrap();
        old.execute_batch("CREATE TABLE players (game INTEGER, player INTEGER, callsign TEXT, PRIMARY KEY (game, player)) WITHOUT ROWID;
            INSERT INTO players VALUES (1, 263, 'Лис');").unwrap();
        drop(old);

        let mut recorder = Recorder::open(&path).unwrap();
        for color in [3, 12] {
            recorder.record(&game(PlayerSnapshot { color, ..player(HOUR, 60.0, VitalsType::Alive, HOUR) }));
        }
        let history = History::open(&path).unwrap();
        let day = history.read(1, 0, DAY as i64).unwrap();
        assert_eq!((day.color(7), day.color(263)), (12, 7));

        drop((recorder, history));
        std::fs::remove_dir_all(folder).unwrap();
    }
}
