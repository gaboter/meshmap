use std::f64::consts::PI;
use std::ops::RangeInclusive;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Layer {
    Osm,
    Contours,
    Satellite,
}

impl Layer {
    pub fn zooms(self) -> RangeInclusive<u8> {
        match self {
            Self::Osm => 0..=14,
            Self::Contours => 4..=13,
            Self::Satellite => 0..=12,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Tile {
    pub layer: Layer,
    pub zoom: u8,
    pub x: u32,
    pub y: u32,
}

impl Tile {
    pub fn exists(self) -> bool {
        self.layer.zooms().contains(&self.zoom) && self.x < 1 << self.zoom && self.y < 1 << self.zoom
    }
}

/// Прямоугольник на карте в градусах.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Area {
    pub south: f64,
    pub west: f64,
    pub north: f64,
    pub east: f64,
}

/// Край карты в проекции Меркатора.
const MAX_LAT: f64 = 85.051;

impl Area {
    pub fn is_valid(&self) -> bool {
        self.south < self.north && self.west < self.east && self.south >= -90.0 && self.north <= 90.0 && self.west >= -180.0 && self.east <= 180.0
    }

    /// Плитки, которые нужны, чтобы видеть область на всех масштабах.
    pub fn tiles(&self) -> impl Iterator<Item = Tile> + '_ {
        [Layer::Osm, Layer::Contours].into_iter().flat_map(move |layer| layer.zooms().flat_map(move |zoom| self.tiles_at(layer, zoom)))
    }

    /// Сколько плиток самой карты уйдёт на область. Считается без перебора: рамку могут растянуть на весь мир.
    pub fn count_osm(&self) -> u64 {
        Layer::Osm
            .zooms()
            .map(|zoom| {
                let (columns, rows) = self.span(zoom);
                columns.count() as u64 * rows.count() as u64
            })
            .sum()
    }

    pub fn contains(&self, tile: Tile) -> bool {
        let (columns, rows) = self.span(tile.zoom);
        columns.contains(&tile.x) && rows.contains(&tile.y)
    }

    fn tiles_at(&self, layer: Layer, zoom: u8) -> impl Iterator<Item = Tile> {
        let (columns, rows) = self.span(zoom);
        columns.flat_map(move |x| rows.clone().map(move |y| Tile { layer, zoom, x, y }))
    }

    fn span(&self, zoom: u8) -> (RangeInclusive<u32>, RangeInclusive<u32>) {
        let side = f64::from(1u32 << zoom);
        let last = (1u32 << zoom) - 1;
        let column = |lon: f64| (((lon + 180.0) / 360.0 * side) as u32).min(last);
        let row = |lat: f64| {
            let lat = lat.clamp(-MAX_LAT, MAX_LAT).to_radians();
            (((1.0 - (lat.tan() + 1.0 / lat.cos()).ln() / PI) / 2.0 * side) as u32).min(last)
        };
        (column(self.west)..=column(self.east), row(self.north)..=row(self.south))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const VYBORG: Area = Area { south: 60.68, west: 28.70, north: 60.74, east: 28.82 };

    #[test]
    fn count_agrees_with_the_list() {
        let osm = VYBORG.tiles().filter(|tile| tile.layer == Layer::Osm).count();
        assert_eq!(VYBORG.count_osm(), osm as u64);
        assert!(VYBORG.tiles().all(|tile| tile.exists() && VYBORG.contains(tile)));
    }

    #[test]
    fn known_place_is_in_the_known_tile() {
        // 60.71, 28.75 на 14-м масштабе, посчитано по формуле из вики OpenStreetMap.
        assert!(VYBORG.contains(Tile { layer: Layer::Osm, zoom: 0, x: 0, y: 0 }));
        let (columns, rows) = Area { south: 60.71, west: 28.75, north: 60.71, east: 28.75 }.span(14);
        assert_eq!((*columns.start(), *rows.start()), (9500, 4692));
    }

    #[test]
    fn whole_world_is_counted_quickly() {
        let world = Area { south: -90.0, west: -180.0, north: 90.0, east: 180.0 };
        assert_eq!(world.count_osm(), (0..=14).map(|zoom| 4u64.pow(zoom)).sum::<u64>());
    }
}
