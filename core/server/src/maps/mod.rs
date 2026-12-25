//! Свои карты: KMZ, KML, готовые плитки и картинки, положенные на землю.
//!
//! Каждая карта лежит в своей папке: исходный файл, картинки и описание `map.json`.

mod archive;
mod drawing;
mod kml;
mod library;
mod mbtiles;
mod picture;
mod pmtiles;

pub use drawing::{Drawing, GroundImage, Move, Place, TileFile};
pub use library::{MapView, Maps, SharedMap, Spot};

/// Почему файл не стал картой. Текст видит человек.
#[derive(Debug, PartialEq, Eq)]
pub struct NotAMap(pub String);

impl NotAMap {
    fn new(text: impl Into<String>) -> Self {
        Self(text.into())
    }
}

impl From<std::io::Error> for NotAMap {
    fn from(error: std::io::Error) -> Self {
        Self(format!("Файл не прочитался: {error}"))
    }
}

type Result<T> = std::result::Result<T, NotAMap>;
