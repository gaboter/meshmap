use std::f64::consts::PI;

use serde::{Deserialize, Serialize};

use crate::tiles::Area;

/// Широта и долгота. На страницу уходит парой `[долгота, широта]`, как принято у MapLibre.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(from = "[f64; 2]", into = "[f64; 2]")]
pub struct Place {
    pub lat: f64,
    pub lon: f64,
}

impl From<[f64; 2]> for Place {
    fn from([lon, lat]: [f64; 2]) -> Self {
        Self { lat, lon }
    }
}

impl From<Place> for [f64; 2] {
    fn from(place: Place) -> Self {
        [place.lon, place.lat]
    }
}

/// Всё, что своя карта рисует поверх обычной. Цвета в виде `#rrggbbaa`.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Drawing {
    pub images: Vec<GroundImage>,
    pub pins: Vec<Pin>,
    pub strokes: Vec<Stroke>,
    pub areas: Vec<Zone>,
    pub tiles: Option<TileFile>,
}

/// Картинка на земле. Углы по часовой стрелке от левого верхнего.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct GroundImage {
    pub file: String,
    pub corners: [Place; 4],
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Pin {
    pub place: Place,
    pub title: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Stroke {
    pub places: Vec<Place>,
    pub color: String,
    pub width: f32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Zone {
    pub edge: Vec<Place>,
    pub fill: String,
    pub line: String,
}

/// Файл с готовыми плитками-картинками.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TileFile {
    pub min_zoom: u8,
    pub max_zoom: u8,
    pub bounds: Option<Area>,
}

impl Drawing {
    pub fn is_empty(&self) -> bool {
        self.images.is_empty() && self.pins.is_empty() && self.strokes.is_empty() && self.areas.is_empty() && self.tiles.is_none()
    }

    /// Картинки, линии и зоны можно подвинуть. У готовых плиток место записано в самом файле.
    pub fn can_move(&self) -> bool {
        self.tiles.is_none()
    }

    pub fn count_points(&self) -> usize {
        self.pins.len()
    }

    pub fn bounds(&self) -> Option<Area> {
        if let Some(tiles) = &self.tiles {
            return tiles.bounds;
        }
        let mut all = self.places().peekable();
        all.peek()?;
        let nowhere = Area { south: f64::MAX, west: f64::MAX, north: f64::MIN, east: f64::MIN };
        Some(all.fold(nowhere, |area, place| Area {
            south: area.south.min(place.lat),
            west: area.west.min(place.lon),
            north: area.north.max(place.lat),
            east: area.east.max(place.lon),
        }))
    }

    /// Та же карта на новом месте.
    pub fn moved(&self, shift: &Move) -> Self {
        let Some(area) = self.bounds() else { return self.clone() };
        let center = center_of(&area);
        let put = |place: &Place| shift.apply(center, *place);
        Self {
            images: self.images.iter().map(|image| GroundImage { file: image.file.clone(), corners: image.corners.map(|place| put(&place)) }).collect(),
            pins: self.pins.iter().map(|pin| Pin { place: put(&pin.place), title: pin.title.clone() }).collect(),
            strokes: self.strokes.iter().map(|stroke| Stroke { places: stroke.places.iter().map(put).collect(), ..stroke.clone() }).collect(),
            areas: self.areas.iter().map(|zone| Zone { edge: zone.edge.iter().map(put).collect(), ..zone.clone() }).collect(),
            tiles: self.tiles.clone(),
        }
    }

    fn places(&self) -> impl Iterator<Item = &Place> {
        let images = self.images.iter().flat_map(|image| &image.corners);
        let pins = self.pins.iter().map(|pin| &pin.place);
        let strokes = self.strokes.iter().flat_map(|stroke| &stroke.places);
        images.chain(pins).chain(strokes).chain(self.areas.iter().flat_map(|zone| &zone.edge))
    }
}

/// Насколько человек подвинул карту. Считается на плоскости Меркатора, поэтому прямые углы остаются прямыми.
/// Страница считает так же, см. `web/js/maps/move.js`.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Move {
    pub scale: f64,
    /// По часовой стрелке, градусы.
    pub turn: f64,
    /// Сдвиг в долях ширины мира.
    pub dx: f64,
    pub dy: f64,
}

impl Move {
    pub const NONE: Self = Self { scale: 1.0, turn: 0.0, dx: 0.0, dy: 0.0 };

    pub fn is_sane(&self) -> bool {
        [self.scale, self.turn, self.dx, self.dy].iter().all(|value| value.is_finite())
            && (1e-4..=1e4).contains(&self.scale)
            && self.dx.abs() <= 1.0
            && self.dy.abs() <= 1.0
    }

    fn apply(&self, center: (f64, f64), place: Place) -> Place {
        let (x, y) = to_plane(place);
        let (x, y) = (x - center.0, y - center.1);
        let (sin, cos) = self.turn.to_radians().sin_cos();
        from_plane((
            center.0 + self.dx + self.scale * (x * cos - y * sin),
            center.1 + self.dy + self.scale * (x * sin + y * cos),
        ))
    }
}

fn center_of(area: &Area) -> (f64, f64) {
    let (west, north) = to_plane(Place { lat: area.north, lon: area.west });
    let (east, south) = to_plane(Place { lat: area.south, lon: area.east });
    ((west + east) / 2.0, (north + south) / 2.0)
}

/// Весь мир в квадрате от 0 до 1, ось `y` вниз.
fn to_plane(place: Place) -> (f64, f64) {
    let lat = place.lat.clamp(-85.051, 85.051).to_radians();
    ((place.lon + 180.0) / 360.0, (1.0 - (lat.tan() + 1.0 / lat.cos()).ln() / PI) / 2.0)
}

fn from_plane((x, y): (f64, f64)) -> Place {
    Place { lat: (PI * (1.0 - 2.0 * y)).sinh().atan().to_degrees(), lon: x * 360.0 - 180.0 }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn picture() -> Drawing {
        let at = |lon, lat| Place { lon, lat };
        let corners = [at(28.70, 60.75), at(28.80, 60.75), at(28.80, 60.70), at(28.70, 60.70)];
        Drawing { images: vec![GroundImage { file: "image-0.png".into(), corners }], ..Drawing::default() }
    }

    #[test]
    fn no_move_keeps_every_place() {
        let moved = picture().moved(&Move::NONE);
        for (before, after) in picture().images[0].corners.iter().zip(moved.images[0].corners) {
            assert!((before.lat - after.lat).abs() < 1e-9 && (before.lon - after.lon).abs() < 1e-9);
        }
    }

    #[test]
    fn half_turn_swaps_opposite_corners() {
        let turned = picture().moved(&Move { turn: 180.0, ..Move::NONE });
        let (before, after) = (picture().images[0].corners, turned.images[0].corners);
        assert!((before[0].lat - after[2].lat).abs() < 1e-9 && (before[0].lon - after[2].lon).abs() < 1e-9);
    }
}
