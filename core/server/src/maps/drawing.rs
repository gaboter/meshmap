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

    /// Тот же сдвиг, каким его понимает телефон. `None`: карта лежит как в файле.
    pub fn place_for_phone(&self, shift: &Move) -> Option<Move> {
        let bounds = self.bounds().filter(|_| self.can_move() && *shift != Move::NONE)?;
        Some(shift.about_origin(center_of(&bounds)))
    }

    fn places(&self) -> impl Iterator<Item = &Place> {
        let images = self.images.iter().flat_map(|image| &image.corners);
        let pins = self.pins.iter().map(|pin| &pin.place);
        let strokes = self.strokes.iter().flat_map(|stroke| &stroke.places);
        images.chain(pins).chain(strokes).chain(self.areas.iter().flat_map(|zone| &zone.edge))
    }
}

/// Насколько человек подвинул карту. Считается на плоскости Меркатора, поэтому прямые углы остаются прямыми.
/// Масштаб и поворот идут вокруг середины карты. Страница считает так же, см. `web/js/maps/move.js`.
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

    /// Телефон масштабирует и поворачивает от начала плоскости, см. `MapMove` в `app/atlas`.
    /// Разница между двумя серединами уходит в сдвиг.
    fn about_origin(&self, (x, y): (f64, f64)) -> Self {
        let (sin, cos) = self.turn.to_radians().sin_cos();
        Self {
            dx: x + self.dx - self.scale * (x * cos - y * sin),
            dy: y + self.dy - self.scale * (x * sin + y * cos),
            ..*self
        }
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

#[cfg(test)]
mod tests {
    use super::*;

    fn picture() -> Drawing {
        let at = |lon, lat| Place { lon, lat };
        let corners = [at(28.70, 60.75), at(28.80, 60.75), at(28.80, 60.70), at(28.70, 60.70)];
        Drawing { images: vec![GroundImage { file: "image-0.png".into(), corners }], ..Drawing::default() }
    }

    /// Так считает страница, `movePoint` в `web/js/maps/move.js`.
    fn on_page(shift: &Move, center: (f64, f64), (x, y): (f64, f64)) -> (f64, f64) {
        let (sin, cos) = shift.turn.to_radians().sin_cos();
        let (x, y) = (x - center.0, y - center.1);
        (center.0 + shift.dx + shift.scale * (x * cos - y * sin), center.1 + shift.dy + shift.scale * (x * sin + y * cos))
    }

    /// Так считает телефон, `MapMove.point` в `app/atlas`.
    fn on_phone(place: &Move, (x, y): (f64, f64)) -> (f64, f64) {
        let (sin, cos) = place.turn.to_radians().sin_cos();
        (place.scale * (x * cos - y * sin) + place.dx, place.scale * (x * sin + y * cos) + place.dy)
    }

    #[test]
    fn phone_puts_every_corner_where_the_page_does() {
        let drawing = picture();
        let center = center_of(&drawing.bounds().unwrap());
        for shift in [
            Move { dx: 0.001, dy: -0.002, ..Move::NONE },
            Move { turn: 90.0, ..Move::NONE },
            Move { scale: 2.5, ..Move::NONE },
            Move { scale: 0.4, turn: -137.0, dx: -0.01, dy: 0.02 },
        ] {
            let place = drawing.place_for_phone(&shift).unwrap();
            assert_eq!((place.scale, place.turn), (shift.scale, shift.turn));
            for corner in drawing.images[0].corners.map(to_plane) {
                let (page, phone) = (on_page(&shift, center, corner), on_phone(&place, corner));
                assert!((page.0 - phone.0).abs() < 1e-12 && (page.1 - phone.1).abs() < 1e-12, "{shift:?}: {page:?} и {phone:?}");
            }
        }
    }

    #[test]
    fn untouched_map_and_ready_tiles_have_no_place() {
        assert_eq!(picture().place_for_phone(&Move::NONE), None);
        let tiles = TileFile { min_zoom: 0, max_zoom: 1, bounds: picture().bounds() };
        let tiles = Drawing { tiles: Some(tiles), ..Drawing::default() };
        assert_eq!(tiles.place_for_phone(&Move { turn: 5.0, ..Move::NONE }), None);
    }
}
