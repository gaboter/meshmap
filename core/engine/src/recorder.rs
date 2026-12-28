use meshmap_proto::{GeoPoint, VitalsId};
use meshmap_store::{GameId, Store, StoreError, TrackId, TrackPoint};

use crate::api::{Fix, Now};
use crate::snapshot::RecordingSnapshot;

/// Место с большей ошибкой в трек не пишем.
const MAX_ACCURACY_M: f64 = 50.0;
/// Сдвиг меньше этого стоящему человеку мог приписать сам GPS.
const MIN_STEP_M: f64 = 5.0;
/// Стоим на месте: точка всё равно нужна, иначе в треке не видно времени.
const REST_POINT_MS: u64 = 60_000;
const SAVE_EVERY_MS: u64 = 10_000;
/// Приложение закрылось ненадолго: это всё тот же трек.
const RESUME_WITHIN_MS: u64 = 10 * 60_000;
/// Если место на телефоне кончилось, держим в памяти не больше нескольких часов.
const MAX_UNSAVED: usize = 5_000;

struct Recording {
    track: Option<TrackId>,
    started_at: u64,
    last: TrackPoint,
    meters: f64,
}

/// Пишет мой трек, пока открыта игра.
#[derive(Default)]
pub(crate) struct Recorder {
    enabled: bool,
    recording: Option<Recording>,
    unsaved: Vec<TrackPoint>,
    saved_at: u64,
    failed: bool,
}

impl Recorder {
    pub fn new(enabled: bool) -> Self {
        Self { enabled, ..Self::default() }
    }

    pub fn set_enabled(&mut self, on: bool, store: &mut Store, game: Option<GameId>) {
        if !on {
            self.stop(store, game);
        }
        self.enabled = on;
    }

    pub fn current(&self) -> Option<TrackId> {
        self.recording.as_ref().and_then(|recording| recording.track)
    }

    /// `true`, если точка попала в трек.
    pub fn fix(&mut self, fix: &Fix, vitals: VitalsId, game: GameId, store: &Store, now: Now) -> bool {
        let point = GeoPoint { lat: fix.lat, lon: fix.lon };
        if !self.enabled || fix.accuracy > MAX_ACCURACY_M || !point.is_valid() {
            return false;
        }
        let here = TrackPoint { at: now.unix_ms, point, vitals };
        let Some(recording) = &mut self.recording else {
            self.recording = Some(Self::resume(game, here, store).unwrap_or(Recording {
                track: None,
                started_at: here.at,
                last: here,
                meters: 0.0,
            }));
            self.unsaved.push(here);
            return true;
        };
        let step = recording.last.point.distance_m(&point);
        let moved = step >= MIN_STEP_M.max(fix.accuracy);
        let rested = here.at.saturating_sub(recording.last.at) >= REST_POINT_MS;
        if here.at <= recording.last.at || !(moved || rested || vitals != recording.last.vitals) {
            return false;
        }
        // Пока человек стоит, трек не дрожит вместе с GPS.
        let next = if moved { here } else { TrackPoint { point: recording.last.point, ..here } };
        recording.meters += if moved { step } else { 0.0 };
        recording.last = next;
        if self.unsaved.len() < MAX_UNSAVED {
            self.unsaved.push(next);
        }
        true
    }

    fn resume(game: GameId, here: TrackPoint, store: &Store) -> Option<Recording> {
        let track = store.last_track(game).ok()??;
        (here.at.saturating_sub(track.ended_at) <= RESUME_WITHIN_MS && here.at > track.ended_at).then_some(Recording {
            track: Some(track.id),
            started_at: track.started_at,
            last: here,
            meters: track.meters,
        })
    }

    /// `true`, если изменилось то, что видно на экране.
    pub fn tick(&mut self, store: &mut Store, game: GameId, now: Now) -> bool {
        if now.steady_ms.saturating_sub(self.saved_at) < SAVE_EVERY_MS {
            return false;
        }
        self.saved_at = now.steady_ms;
        let failed = self.save(store, game).is_err();
        let changed = failed != self.failed;
        self.failed = failed;
        changed
    }

    pub fn stop(&mut self, store: &mut Store, game: Option<GameId>) {
        if let Some(game) = game {
            // Если место кончилось, сделать уже ничего нельзя: на экране об этом сказано.
            let _ = self.save(store, game);
        }
        self.recording = None;
        self.unsaved.clear();
        self.failed = false;
    }

    pub fn snapshot(&self) -> RecordingSnapshot {
        let recording = self.recording.as_ref();
        RecordingSnapshot {
            on: self.enabled,
            failed: self.failed,
            started_at: recording.map(|recording| recording.started_at),
            meters: recording.map_or(0.0, |recording| recording.meters),
        }
    }

    fn save(&mut self, store: &mut Store, game: GameId) -> Result<(), StoreError> {
        let Some(recording) = self.recording.as_mut().filter(|_| !self.unsaved.is_empty()) else { return Ok(()) };
        let track = match recording.track {
            Some(track) => track,
            None => *recording.track.insert(store.add_track(game, recording.started_at)?),
        };
        store.extend_track(track, &self.unsaved, recording.meters)?;
        self.unsaved.clear();
        Ok(())
    }
}
