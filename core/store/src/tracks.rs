//! Записи моих треков. По сети они не ходят.

use meshmap_proto::{GeoPoint, Vitals};
use rusqlite::{params, OptionalExtension, Row};

use crate::{GameId, Result, Store};

pub(crate) const SCHEMA: &str = "
    CREATE TABLE IF NOT EXISTS tracks (
        id         INTEGER PRIMARY KEY AUTOINCREMENT,
        game       INTEGER REFERENCES games(id) ON DELETE SET NULL,
        started_at INTEGER NOT NULL,
        ended_at   INTEGER NOT NULL,
        meters     REAL    NOT NULL
    );

    CREATE TABLE IF NOT EXISTS track_points (
        track  INTEGER NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
        at     INTEGER NOT NULL,
        lat    REAL    NOT NULL,
        lon    REAL    NOT NULL,
        vitals INTEGER NOT NULL,
        PRIMARY KEY (track, at)
    ) WITHOUT ROWID;
";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct TrackId(pub i64);

/// Время в миллисекундах Unix.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct StoredTrack {
    pub id: TrackId,
    pub game: Option<GameId>,
    pub started_at: u64,
    pub ended_at: u64,
    pub meters: f64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TrackPoint {
    pub at: u64,
    pub point: GeoPoint,
    pub vitals: Vitals,
}

impl Store {
    pub fn tracks(&self) -> Result<Vec<StoredTrack>> {
        let mut query =
            self.db.prepare_cached("SELECT id, game, started_at, ended_at, meters FROM tracks ORDER BY started_at DESC")?;
        let tracks = query.query_map([], read_track)?.collect::<std::result::Result<_, _>>()?;
        Ok(tracks)
    }

    pub fn last_track(&self, game: GameId) -> Result<Option<StoredTrack>> {
        let mut query = self.db.prepare_cached(
            "SELECT id, game, started_at, ended_at, meters FROM tracks WHERE game = ?1 ORDER BY started_at DESC LIMIT 1",
        )?;
        Ok(query.query_row([game.0], read_track).optional()?)
    }

    pub fn add_track(&self, game: GameId, started_at: u64) -> Result<TrackId> {
        self.db.execute(
            "INSERT INTO tracks (game, started_at, ended_at, meters) VALUES (?1, ?2, ?2, 0)",
            params![game.0, started_at as i64],
        )?;
        Ok(TrackId(self.db.last_insert_rowid()))
    }

    /// Дописывает точки и новую общую длину.
    pub fn extend_track(&mut self, track: TrackId, points: &[TrackPoint], meters: f64) -> Result<()> {
        let transaction = self.db.transaction()?;
        {
            let mut insert = transaction.prepare_cached("INSERT OR REPLACE INTO track_points VALUES (?1, ?2, ?3, ?4, ?5)")?;
            for TrackPoint { at, point, vitals } in points {
                insert.execute(params![track.0, *at as i64, point.lat, point.lon, *vitals as u8])?;
            }
        }
        transaction.execute(
            "UPDATE tracks SET meters = ?2, ended_at = (SELECT MAX(at) FROM track_points WHERE track = ?1) WHERE id = ?1",
            params![track.0, meters],
        )?;
        Ok(transaction.commit()?)
    }

    pub fn track_points(&self, track: TrackId) -> Result<Vec<TrackPoint>> {
        let mut query =
            self.db.prepare_cached("SELECT at, lat, lon, vitals FROM track_points WHERE track = ?1 ORDER BY at")?;
        let points = query
            .query_map([track.0], |row| {
                Ok(TrackPoint {
                    at: row.get::<_, i64>(0)? as u64,
                    point: GeoPoint { lat: row.get(1)?, lon: row.get(2)? },
                    vitals: Vitals::try_from(row.get::<_, u8>(3)?).unwrap_or(Vitals::Alive),
                })
            })?
            .collect::<std::result::Result<_, _>>()?;
        Ok(points)
    }

    pub fn delete_track(&self, track: TrackId) -> Result<()> {
        self.db.execute("DELETE FROM tracks WHERE id = ?1", [track.0])?;
        Ok(())
    }
}

fn read_track(row: &Row) -> rusqlite::Result<StoredTrack> {
    Ok(StoredTrack {
        id: TrackId(row.get(0)?),
        game: row.get::<_, Option<i64>>(1)?.map(GameId),
        started_at: row.get::<_, i64>(2)? as u64,
        ended_at: row.get::<_, i64>(3)? as u64,
        meters: row.get(4)?,
    })
}
