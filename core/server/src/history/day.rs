use std::collections::BTreeMap;

use meshmap_engine::{PaintType, VitalsSnapshot};
use serde::Serialize;

use super::Point;

/// Кусок истории, готовый уйти на страницу.
///
/// За день у сотни игроков набирается миллион точек, поэтому они идут не JSON, а числами подряд:
/// длина заголовка (`u32`), заголовок JSON с пробелами до кратного четырём, затем столбцы
/// `at` (`i32`, мс от `from`), `lat`, `lon` (`i32`), `course` (`i16`, −1 нет), `speed`, `accuracy` (`u16`).
/// Всё от младшего байта. Игроки идут подряд, сколько у кого точек, сказано в заголовке.
#[derive(Debug)]
pub struct Day {
    from: i64,
    /// С какого времени через сколько секунд место считалось устаревшим.
    paces: Vec<(i64, u32)>,
    players: BTreeMap<u32, Track>,
}

#[derive(Debug)]
pub(super) struct Track {
    pub callsign: String,
    pub color: PaintType,
    /// С какого времени какое состояние.
    pub vitals: Vec<(i64, u16)>,
    /// Вид каждого состояния из `vitals`.
    pub looks: Vec<VitalsSnapshot>,
    pub points: Vec<Point>,
}

#[derive(Serialize)]
struct Header<'a> {
    from: i64,
    count: usize,
    paces: &'a [(i64, u32)],
    players: Vec<Entry<'a>>,
}

#[derive(Serialize)]
struct Entry<'a> {
    id: u32,
    callsign: &'a str,
    color: PaintType,
    count: usize,
    /// Пары «с какого времени» и номер состояния из `looks`.
    vitals: &'a [(i64, u16)],
    looks: &'a [VitalsSnapshot],
}

impl Day {
    pub(super) fn new(from: i64, paces: Vec<(i64, u32)>) -> Self {
        Self { from, paces, players: BTreeMap::new() }
    }

    pub(super) fn add_player(&mut self, player: u32, track: Track) {
        self.players.insert(player, track);
    }

    pub(super) fn add_point(&mut self, player: u32, point: Point) {
        if let Some(track) = self.players.get_mut(&player) {
            track.points.push(point);
        }
    }

    #[cfg(test)]
    pub(super) fn paces(&self) -> &[(i64, u32)] {
        &self.paces
    }

    #[cfg(test)]
    pub(super) fn track(&self, player: u32) -> &Track {
        &self.players[&player]
    }

    pub fn encode(&self) -> Vec<u8> {
        let all = || self.players.values().flat_map(|track| &track.points);
        let count = all().count();
        let players = self
            .players
            .iter()
            .map(|(id, track)| Entry {
                id: *id,
                callsign: &track.callsign,
                color: track.color,
                count: track.points.len(),
                vitals: &track.vitals,
                looks: &track.looks,
            })
            .collect();
        let mut header = serde_json::to_vec(&Header { from: self.from, count, paces: &self.paces, players }).expect("числа и строки");
        header.resize(header.len().next_multiple_of(4), b' ');

        let mut out = Vec::with_capacity(4 + header.len() + count * 18);
        out.extend((header.len() as u32).to_le_bytes());
        out.extend(header);
        all().for_each(|point| out.extend(((point.at - self.from) as i32).to_le_bytes()));
        all().for_each(|point| out.extend(point.lat.to_le_bytes()));
        all().for_each(|point| out.extend(point.lon.to_le_bytes()));
        all().for_each(|point| out.extend(point.course.unwrap_or(-1).to_le_bytes()));
        all().for_each(|point| out.extend(point.speed.to_le_bytes()));
        all().for_each(|point| out.extend(point.accuracy.to_le_bytes()));
        out
    }
}
