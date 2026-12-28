//! Хранение на телефоне: игры, их ключи и последние версии всех ячеек.

mod tracks;

use std::path::Path;

use meshmap_proto::{CellKey, CellKind, PlayerId, Record, Stamp};
use rusqlite::{params, Connection, OptionalExtension, Row};
use thiserror::Error;

pub use tracks::{StoredTrack, TrackId, TrackPoint};

const SCHEMA: &str = "
    CREATE TABLE IF NOT EXISTS settings (
        name  TEXT PRIMARY KEY,
        value TEXT NOT NULL
    ) WITHOUT ROWID;

    CREATE TABLE IF NOT EXISTS games (
        id         INTEGER PRIMARY KEY AUTOINCREMENT,
        invite     TEXT    NOT NULL,
        identity   BLOB    NOT NULL,
        joined     INTEGER NOT NULL,
        opened_at  INTEGER NOT NULL,
        solo       INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS cells (
        game   INTEGER NOT NULL REFERENCES games(id) ON DELETE CASCADE,
        author INTEGER NOT NULL,
        kind   INTEGER NOT NULL,
        slot   INTEGER NOT NULL,
        stamp  INTEGER NOT NULL,
        sealed BLOB    NOT NULL,
        PRIMARY KEY (game, author, kind, slot)
    ) WITHOUT ROWID;
";

#[derive(Debug, Error)]
#[error("хранилище: {0}")]
pub struct StoreError(#[from] rusqlite::Error);

type Result<T> = std::result::Result<T, StoreError>;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct GameId(pub i64);

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StoredGame {
    pub id: GameId,
    /// Код отряда целиком, как в QR.
    pub invite: String,
    pub identity: [u8; 32],
    /// Когда я вошёл, секунды от начала игры.
    pub joined: u32,
    /// Когда игру открывали последний раз, секунды Unix.
    pub opened_at: u64,
    /// Карта без отряда: радио не включается.
    pub solo: bool,
}

pub struct Store {
    db: Connection,
}

impl Store {
    pub fn open(path: &Path) -> Result<Self> {
        Self::prepare(Connection::open(path)?)
    }

    pub fn in_memory() -> Result<Self> {
        Self::prepare(Connection::open_in_memory()?)
    }

    fn prepare(db: Connection) -> Result<Self> {
        // WAL переживает внезапное выключение телефона и не требует записи на диск при каждой правке.
        db.pragma_update(None, "journal_mode", "WAL")?;
        db.pragma_update(None, "synchronous", "NORMAL")?;
        db.pragma_update(None, "foreign_keys", true)?;
        db.execute_batch(SCHEMA)?;
        db.execute_batch(tracks::SCHEMA)?;
        Ok(Self { db })
    }

    pub fn setting(&self, name: &str) -> Result<Option<String>> {
        let mut query = self.db.prepare_cached("SELECT value FROM settings WHERE name = ?1")?;
        Ok(query.query_row([name], |row| row.get(0)).optional()?)
    }

    pub fn set_setting(&self, name: &str, value: Option<&str>) -> Result<()> {
        match value {
            Some(value) => self.db.execute("INSERT OR REPLACE INTO settings VALUES (?1, ?2)", [name, value])?,
            None => self.db.execute("DELETE FROM settings WHERE name = ?1", [name])?,
        };
        Ok(())
    }

    pub fn games(&self) -> Result<Vec<StoredGame>> {
        let mut query = self
            .db
            .prepare_cached("SELECT id, invite, identity, joined, opened_at, solo FROM games ORDER BY opened_at DESC")?;
        let games = query.query_map([], read_game)?.collect::<std::result::Result<_, _>>()?;
        Ok(games)
    }

    pub fn add_game(&self, invite: &str, identity: &[u8; 32], joined: u32, opened_at: u64, solo: bool) -> Result<GameId> {
        self.db.execute(
            "INSERT INTO games (invite, identity, joined, opened_at, solo) VALUES (?1, ?2, ?3, ?4, ?5)",
            params![invite, identity, joined, opened_at as i64, solo],
        )?;
        Ok(GameId(self.db.last_insert_rowid()))
    }

    pub fn touch_game(&self, game: GameId, joined: u32, opened_at: u64) -> Result<()> {
        self.db.execute(
            "UPDATE games SET joined = ?2, opened_at = ?3 WHERE id = ?1",
            params![game.0, joined, opened_at as i64],
        )?;
        Ok(())
    }

    /// Удаляет игру вместе с ключами и всеми данными.
    pub fn delete_game(&self, game: GameId) -> Result<()> {
        self.db.execute("DELETE FROM games WHERE id = ?1", [game.0])?;
        Ok(())
    }

    pub fn cells(&self, game: GameId) -> Result<Vec<Record>> {
        let mut query =
            self.db.prepare_cached("SELECT author, kind, slot, stamp, sealed FROM cells WHERE game = ?1")?;
        let mut rows = query.query([game.0])?;
        let mut records = Vec::new();
        while let Some(row) = rows.next()? {
            // Вид, которого эта версия не знает, пропускаем: его могла записать более новая.
            if let Ok(kind) = CellKind::try_from(row.get::<_, u8>(1)?) {
                records.push(Record {
                    key: CellKey { author: PlayerId(row.get(0)?), kind, slot: row.get(2)? },
                    stamp: Stamp::from_secs(row.get(3)?),
                    sealed: row.get(4)?,
                });
            }
        }
        Ok(records)
    }

    /// Код отряда сменился: вместе с ним меняются шифр всех ячеек и сам код.
    pub fn change_code(&mut self, game: GameId, invite: &str, records: &[Record]) -> Result<()> {
        let transaction = self.db.transaction()?;
        transaction.execute("UPDATE games SET invite = ?2 WHERE id = ?1", params![game.0, invite])?;
        transaction.execute("DELETE FROM cells WHERE game = ?1", [game.0])?;
        insert_cells(&transaction, game, records)?;
        Ok(transaction.commit()?)
    }

    pub fn save_cells<'a>(&mut self, game: GameId, records: impl IntoIterator<Item = &'a Record>) -> Result<()> {
        let transaction = self.db.transaction()?;
        insert_cells(&transaction, game, records)?;
        Ok(transaction.commit()?)
    }

    pub fn delete_cells(&mut self, game: GameId, keys: &[CellKey]) -> Result<()> {
        let transaction = self.db.transaction()?;
        for key in keys {
            transaction.execute(
                "DELETE FROM cells WHERE game = ?1 AND author = ?2 AND kind = ?3 AND slot = ?4",
                params![game.0, key.author.0, key.kind as u8, key.slot],
            )?;
        }
        Ok(transaction.commit()?)
    }
}

fn insert_cells<'a>(db: &Connection, game: GameId, records: impl IntoIterator<Item = &'a Record>) -> Result<()> {
    let mut insert = db.prepare_cached("INSERT OR REPLACE INTO cells VALUES (?1, ?2, ?3, ?4, ?5, ?6)")?;
    for Record { key, stamp, sealed } in records {
        insert.execute(params![game.0, key.author.0, key.kind as u8, key.slot, stamp.secs(), sealed])?;
    }
    Ok(())
}

fn read_game(row: &Row) -> rusqlite::Result<StoredGame> {
    Ok(StoredGame {
        id: GameId(row.get(0)?),
        invite: row.get(1)?,
        identity: row.get(2)?,
        joined: row.get(3)?,
        opened_at: row.get::<_, i64>(4)? as u64,
        solo: row.get(5)?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshmap_proto::{GeoPoint, VitalsId};

    #[test]
    fn game_disappears_with_its_cells() {
        let mut store = Store::in_memory().unwrap();
        let game = store.add_game("code", &[1; 32], 0, 5, false).unwrap();
        let record = Record {
            key: CellKey { author: PlayerId(u32::MAX), kind: CellKind::Marker, slot: 3 },
            stamp: Stamp::from_secs(9),
            sealed: vec![1, 2],
        };
        store.save_cells(game, [&record]).unwrap();
        let track = store.add_track(game, 1_000).unwrap();
        let point = TrackPoint { at: 2_000, point: GeoPoint { lat: 60.0, lon: 30.0 }, vitals: VitalsId::DEAD };
        store.extend_track(track, &[point], 12.0).unwrap();
        assert_eq!(store.cells(game).unwrap(), [record]);
        store.delete_game(game).unwrap();
        assert!(store.games().unwrap().is_empty());
        assert!(store.cells(game).unwrap().is_empty());
        // Трек остаётся: он нужен и после игры.
        assert_eq!(store.track_points(track).unwrap(), [point]);
        let kept = StoredTrack { id: track, game: None, started_at: 1_000, ended_at: 2_000, meters: 12.0 };
        assert_eq!(store.tracks().unwrap(), [kept]);
    }
}
