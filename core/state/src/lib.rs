//! Состояние игры, собранное из записей: игроки, метки, следы, капитан и код отряда.

mod captain;
mod picture;
mod squad;
mod trail;
mod world;

pub use picture::picture_id;
pub use squad::{KeyNews, NewCode};
pub use trail::TrailPiece;
pub use world::{MarkerView, Merge, PaceView, PlayerView, ServerView, World};
