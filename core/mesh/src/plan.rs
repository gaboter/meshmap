//! Что важнее отправить соседу прямо сейчас.

use meshmap_proto::{CellKey, CellKind, PlayerId};
use meshmap_state::World;

use crate::Millis;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct Priority {
    rank: u8,
    /// Не слать новую версию той же ячейки чаще этого.
    pub spacing: Millis,
}

/// Насколько запись нужна соседу `peer`.
/// `wide`: соединение с сервером. Канал у него широкий, а расстояние до него ничего не значит.
pub(crate) fn priority(world: &World, key: &CellKey, peer: Option<PlayerId>, wide: bool) -> Priority {
    // Ближним и серверу место уходит так часто, как разрешил отряд, но хотя бы раз в 5 секунд.
    let near = Millis::from(world.pace().pause_secs).min(5) * 1_000;
    let (rank, spacing) = match key.kind {
        CellKind::Status | CellKind::Look => (0, 0),
        // Сначала та часть нового кода, где лежит ключ самого соседа: с ней он сразу догонит отряд.
        CellKind::KeyChange => (u8::from(!peer.is_some_and(|peer| world.has_letter(key, peer))), 0),
        CellKind::Position if wide => (2, near),
        CellKind::Marker | CellKind::Extension => (1, 0),
        CellKind::Position => match world.distance_to(key.author) {
            Some(meters) if meters <= 300.0 => (2, near),
            Some(meters) if meters <= 1_000.0 => (3, 15_000),
            Some(_) => (4, 45_000),
            // Сам я места пока не знаю, поэтому судить о важности других нечем.
            None => (2, near),
        },
        CellKind::Vouch | CellKind::Profile | CellKind::Server | CellKind::Pace => (5, 0),
        CellKind::Picture => (6, 0),
    };
    Priority { rank, spacing }
}
