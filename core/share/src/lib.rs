//! Разовая передача карты отряду по Bluetooth.
//!
//! Предложение расходится от соседа к соседу. Согласившийся сам просит части файла. Кто не соединён с автором,
//! просит соседа, а тот достаёт часть у следующего и пересылает, ничего не сохраняя.
//!
//! Сеть и экран сюда не входят: [`Sharing`] получает сообщения соседей и отдаёт свои.

mod file;
mod offer;
mod sharing;
mod transfer;
mod wire;

pub use offer::{MapOffer, Placement};
pub use sharing::{Moment, Neighbour, Sharing, Stage, ShareError};
