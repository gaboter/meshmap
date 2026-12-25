use std::sync::Arc;

use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::State;
use axum::response::Response;

use super::board::{Board, Sections};
use super::Page;

/// Страница ничего сюда не пишет, всё идёт обычными запросами.
const MAX_MESSAGE: usize = 1024;

pub async fn live(State(page): State<Page>, upgrade: WebSocketUpgrade) -> Response {
    upgrade.protocols(["meshmap"]).max_message_size(MAX_MESSAGE).on_upgrade(|socket| talk(page.board, socket))
}

async fn talk(board: Arc<Board>, mut socket: WebSocket) {
    let mut sections = board.watch();
    let mut shown = Arc::<Sections>::default();
    loop {
        let fresh = sections.borrow_and_update().clone();
        for (name, section) in fresh.iter().filter(|(name, section)| shown.get(*name) != Some(section)) {
            if socket.send(Message::Text(format!("{{\"{name}\":{section}}}").into())).await.is_err() {
                return;
            }
        }
        shown = fresh;
        tokio::select! {
            changed = sections.changed() => if changed.is_err() { return },
            message = socket.recv() => if !matches!(message, Some(Ok(_))) { return },
        }
    }
}
