use std::collections::BTreeMap;

use serde::Serialize;

use super::Point;

/// Кусок истории, готовый уйти на страницу.
///
/// За день у сотни игроков набирается миллион точек, поэтому они идут не JSON, а числами подряд:
/// длина заголовка (`u32`), заголовок JSON с пробелами до кратного четырём, затем столбцы
/// `at` (`i32`, мс от `from`), `lat`, `lon` (`i32`), `heading` (`i16`, −1 нет), `speed`, `accuracy` (`u16`).
/// Всё от младшего байта. Игроки идут подряд, сколько у кого точек, сказано в заголовке.
#[derive(Debug)]
pub struct Day {
    from: i64,
    players: BTreeMap<u32, Track>,
}

#[derive(Debug, Default)]
struct Track {
    callsign: String,
    color: u8,
    vitals: Vec<(i64, u8)>,
    points: Vec<Point>,
}

#[derive(Serialize)]
struct Header<'a> {
    from: i64,
    count: usize,
    players: Vec<Entry<'a>>,
}

#[derive(Serialize)]
struct Entry<'a> {
    id: u32,
    callsign: &'a str,
    color: u8,
    count: usize,
    /// Пары «с какого времени» и «кто»: 0 жив, 1 ранен, 2 мёртв.
    vitals: &'a [(i64, u8)],
}

impl Day {
    pub(super) fn new(from: i64) -> Self {
        Self { from, players: BTreeMap::new() }
    }

    pub(super) fn add_point(&mut self, player: u32, point: Point) {
        self.players.entry(player).or_default().points.push(point);
    }

    pub(super) fn name(&mut self, player: u32, callsign: String, color: u8, vitals: Vec<(i64, u8)>) {
        let track = self.players.entry(player).or_default();
        track.callsign = callsign;
        track.color = color;
        track.vitals = vitals;
    }

    #[cfg(test)]
    pub(super) fn color(&self, player: u32) -> u8 {
        self.players[&player].color
    }

    #[cfg(test)]
    pub(super) fn points(&self, player: u32) -> &[Point] {
        self.players.get(&player).map_or(&[], |track| &track.points)
    }

    #[cfg(test)]
    pub(super) fn vitals(&self, player: u32) -> &[(i64, u8)] {
        self.players.get(&player).map_or(&[], |track| &track.vitals)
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
            })
            .collect();
        let mut header = serde_json::to_vec(&Header { from: self.from, count, players }).expect("числа и строки");
        header.resize(header.len().next_multiple_of(4), b' ');

        let mut out = Vec::with_capacity(4 + header.len() + count * 18);
        out.extend((header.len() as u32).to_le_bytes());
        out.extend(header);
        all().for_each(|point| out.extend(((point.at - self.from) as i32).to_le_bytes()));
        all().for_each(|point| out.extend(point.lat.to_le_bytes()));
        all().for_each(|point| out.extend(point.lon.to_le_bytes()));
        all().for_each(|point| out.extend(point.heading.unwrap_or(-1).to_le_bytes()));
        all().for_each(|point| out.extend(point.speed.to_le_bytes()));
        all().for_each(|point| out.extend(point.accuracy.to_le_bytes()));
        out
    }
}
