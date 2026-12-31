use std::collections::HashMap;
use std::path::Path;

use meshmap_engine::{GameSnapshot, PaceSnapshot, PaintType, PlayerSnapshot, VitalsSnapshot};
use rusqlite::{params, Connection, Result};

use super::{connect, paint_to_text};
use crate::journal::{self, Part};

/// Сравнивает снимки ядра и дописывает в базу то, чего там ещё нет.
pub struct Recorder {
    base: Connection,
    game: i64,
    /// Когда задали частоту обмена, которая уже записана.
    pace_at: Option<u64>,
    known: HashMap<u32, Known>,
}

#[derive(Debug, PartialEq)]
struct Known {
    callsign: String,
    color: PaintType,
    place_at: Option<u64>,
    vitals: Option<(u64, VitalsSnapshot)>,
}

impl Recorder {
    pub fn open(path: &Path) -> Result<Self> {
        Ok(Self { base: connect(path)?, game: 0, pace_at: None, known: HashMap::new() })
    }

    pub fn record(&mut self, game: &GameSnapshot) {
        if game.solo {
            return;
        }
        if self.game != game.id {
            self.game = game.id;
            self.pace_at = None;
            self.known.clear();
        }
        let news: Vec<_> = game
            .players
            .iter()
            .filter(|player| !player.server)
            .map(|player| (player, Known::from(player)))
            .filter(|(player, now)| self.known.get(&player.id) != Some(now))
            .collect();
        if news.is_empty() && game.pace.set_at == self.pace_at {
            return;
        }
        match self.save(&news, &game.pace) {
            Ok(()) => {
                self.pace_at = game.pace.set_at;
                self.known.extend(news.into_iter().map(|(player, now)| (player.id, now)));
            }
            Err(error) => journal::error(Part::Server, "history_not_saved", "История не записалась", &[("why", &error)]),
        }
    }

    fn save(&mut self, news: &[(&PlayerSnapshot, Known)], pace: &PaceSnapshot) -> Result<()> {
        let game = self.game;
        let work = self.base.transaction()?;
        if let Some(since) = pace.set_at.filter(|_| pace.set_at != self.pace_at) {
            work.execute("INSERT OR REPLACE INTO paces VALUES (?1, ?2, ?3)", params![game, since as i64, pace.fresh_ms / 1000])?;
        }
        for (player, now) in news {
            let before = self.known.get(&player.id);
            if before.is_none_or(|before| (&before.callsign, before.color) != (&now.callsign, now.color)) {
                work.prepare_cached("INSERT OR REPLACE INTO players (game, player, callsign, paint) VALUES (?1, ?2, ?3, ?4)")?
                    .execute(params![game, player.id, now.callsign, paint_to_text(now.color)])?;
            }
            if let (Some((since, vitals)), true) = (&now.vitals, before.is_none_or(|before| before.vitals != now.vitals)) {
                work.prepare_cached("INSERT OR REPLACE INTO vitals VALUES (?1, ?2, ?3, ?4)")?
                    .execute(params![game, player.id, *since as i64, vitals.id])?;
                work.prepare_cached("INSERT OR REPLACE INTO looks VALUES (?1, ?2, ?3, ?4, ?5, ?6)")?
                    .execute(params![game, player.id, vitals.id, vitals.title, vitals.sign, paint_to_text(vitals.paint)])?;
            }
            if let (Some(at), Some(place), true) = (player.place_at, player.place, before.is_none_or(|before| before.place_at != now.place_at)) {
                let course = player.course.map(|course| course.rem_euclid(360.0).round() as i16);
                work.prepare_cached("INSERT OR IGNORE INTO points VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)")?.execute(params![
                    game,
                    at as i64,
                    player.id,
                    (place.lat * 1e7).round() as i32,
                    (place.lon * 1e7).round() as i32,
                    course,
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
        Self {
            callsign: player.callsign.clone().unwrap_or_default(),
            color: player.color,
            place_at: player.place_at,
            vitals: player.vitals_since.map(|since| (since, player.vitals.clone())),
        }
    }
}

#[cfg(test)]
mod tests {
    use meshmap_engine::{standard_vitals, PaceType, Place};

    use super::super::History;
    use super::*;

    const HOUR: u64 = 3_600_000;
    const DAY: u64 = 24 * HOUR;

    fn player(at: u64, lat: f64, vitals: usize, since: u64) -> PlayerSnapshot {
        PlayerSnapshot {
            id: 7,
            callsign: Some("Док".into()),
            color: PaintType::Ready { number: 0 },
            server: false,
            vitals: standard_vitals().nth(vitals).unwrap(),
            vitals_since: Some(since),
            place: Some(Place { lat, lon: 30.0 }),
            course: None,
            speed: 1.25,
            accuracy: 5.0,
            place_at: Some(at),
            last_heard: at,
            link: None,
            by_bluetooth: None,
            by_server: None,
            trail_on: false,
            trail: vec![],
        }
    }

    fn game(player: PlayerSnapshot) -> GameSnapshot {
        let rule = PaceType { every_secs: 30, drift_m: 10, pause_secs: 5 };
        GameSnapshot {
            id: 1,
            name: "Отряд".into(),
            solo: false,
            code: String::new(),
            link: None,
            server: None,
            me: 1,
            captain: None,
            pace: PaceSnapshot { rule, fresh_ms: 60_000, set_by: None, set_at: None },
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
            (start, 0, start),
            (start, 0, start),
            (start + 5_000, 0, start),
            // Место прежнее, изменилось только состояние.
            (start + 5_000, 1, start + 6_000),
            (start + DAY, 1, start + 6_000),
        ] {
            recorder.record(&game(player(at, 60.0 + at as f64 / 1e15, vitals, since)));
        }

        let history = History::open(&path).unwrap();
        let days = history.days(1, 0).unwrap();
        assert_eq!(days, [20_000 * DAY as i64, 20_001 * DAY as i64]);

        let first = history.read(1, days[0], days[1]).unwrap();
        assert_eq!(first.track(7).points.iter().map(|point| point.at as u64 - start).collect::<Vec<_>>(), [0, 5_000]);
        assert_eq!(first.track(7).points[0].speed, 125);
        assert_eq!(first.track(7).vitals, [(start as i64, 0), (start as i64 + 6_000, 1)]);

        // Во второй день игрок входит уже раненым.
        let second = history.read(1, days[1], days[1] + DAY as i64).unwrap();
        assert_eq!((second.track(7).points.len(), second.track(7).vitals.as_slice()), (1, &[(start as i64 + 6_000, 1)][..]));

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
        let own = PaintType::Own { rgb: 0x12_34_56 };
        for color in [PaintType::Ready { number: 3 }, own] {
            recorder.record(&game(PlayerSnapshot { color, ..player(HOUR, 60.0, 0, HOUR) }));
        }
        let history = History::open(&path).unwrap();
        let day = history.read(1, 0, DAY as i64).unwrap();
        assert_eq!((day.track(7).color, day.track(263).color), (own, PaintType::Ready { number: 3 }));

        drop((recorder, history));
        std::fs::remove_dir_all(folder).unwrap();
    }

    #[test]
    fn pace_is_kept_from_the_moment_it_was_set() {
        let folder = std::env::temp_dir().join(format!("meshmap-paces-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let path = folder.join("history.db");
        let mut recorder = Recorder::open(&path).unwrap();
        let mut game = game(player(HOUR, 60.0, 0, HOUR));
        for (set_at, fresh_ms) in [(None, 60_000), (Some(2 * HOUR), 330_000), (Some(2 * HOUR), 330_000), (Some(DAY), 60_000)] {
            game.pace = PaceSnapshot { fresh_ms, set_at, ..game.pace };
            recorder.record(&game);
        }
        let history = History::open(&path).unwrap();
        assert_eq!(history.read(1, 0, DAY as i64).unwrap().paces(), [(2 * HOUR as i64, 330)]);
        assert_eq!(history.read(1, DAY as i64, 2 * DAY as i64).unwrap().paces().len(), 2);

        drop((recorder, history));
        std::fs::remove_dir_all(folder).unwrap();
    }

    #[test]
    fn own_state_is_kept_with_its_look() {
        let folder = std::env::temp_dir().join(format!("meshmap-looks-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let path = folder.join("history.db");
        let mut recorder = Recorder::open(&path).unwrap();
        let rest = |title: &str| VitalsSnapshot { id: 3, title: title.into(), sign: 3, paint: PaintType::Own { rgb: 1 } };
        for vitals in [rest("Отдых"), rest("Сон")] {
            recorder.record(&game(PlayerSnapshot { vitals, ..player(HOUR, 60.0, 0, HOUR) }));
        }
        let history = History::open(&path).unwrap();
        let day = history.read(1, 0, DAY as i64).unwrap();
        assert_eq!((day.track(7).vitals.as_slice(), day.track(7).looks.as_slice()), (&[(HOUR as i64, 3)][..], &[rest("Сон")][..]));

        drop((recorder, history));
        std::fs::remove_dir_all(folder).unwrap();
    }
}
