//! Обмен с соседями: кому подключаться, что и в каком порядке отправить.
//!
//! Железа здесь нет. Методы получают событие и текущее время, а возвращают [`Output`].

mod delay;
mod frame;
mod mesh;
mod packet;
mod peers;
mod plan;
mod session;

pub use delay::Delay;
pub use mesh::{Mesh, Output};
pub use session::{LinkId, LinkKind, LinkQuality, LinkReport};

/// Время в миллисекундах от любой точки, лишь бы не шло назад.
pub type Millis = u64;
