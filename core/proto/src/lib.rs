//! Формат данных, которые ходят между телефонами.
//!
//! Игра описывается набором ячеек. У ячейки есть автор, вид и номер, новая версия
//! полностью заменяет старую. По сети ячейка идёт зашифрованной [`Record`].

mod key_change;
mod pace;
mod payload;
mod record;
mod server;
mod vitals;
mod wire;

pub use key_change::{KeyChange, SealedKey};
pub use pace::Pace;
pub use payload::{Extension, GeoPoint, Marker, MarkerKind, MarkerSign, PictureId, Position, Profile, Vouch};
pub use record::{CellKey, CellKind, PlayerId, Record, Stamp, SEAL_LEN};
pub use server::{ServerCard, ServerNote};
pub use vitals::{Look, Paint, Status, VitalsId};
pub use wire::{DecodeError, Reader, Writer};
