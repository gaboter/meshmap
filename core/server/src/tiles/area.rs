use std::ops::RangeInclusive;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Layer {
    Osm,
    Contours,
    Satellite,
}

impl Layer {
    fn zooms(self) -> RangeInclusive<u8> {
        match self {
            Self::Osm => 0..=14,
            Self::Contours => 4..=13,
            Self::Satellite => 0..=12,
        }
    }
}

#[derive(Debug, Clone, Copy)]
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

impl Area {
    pub fn is_valid(&self) -> bool {
        self.south < self.north && self.west < self.east && self.south >= -90.0 && self.north <= 90.0 && self.west >= -180.0 && self.east <= 180.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_real_tiles_are_asked_for() {
        let exists = |layer, zoom, x, y| Tile { layer, zoom, x, y }.exists();
        assert!(exists(Layer::Osm, 14, 9500, 4692) && exists(Layer::Satellite, 0, 0, 0));
        assert!(!exists(Layer::Osm, 2, 4, 0) && !exists(Layer::Osm, 15, 0, 0) && !exists(Layer::Contours, 3, 0, 0));
    }
}
