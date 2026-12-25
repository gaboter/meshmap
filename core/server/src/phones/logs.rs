use std::io::Read;
use std::path::Path;

use axum::http::StatusCode;
use flate2::read::GzDecoder;

use crate::journal::{self, Part, Rolling};
use crate::seal::Seal;

/// Журнал телефона занимает до 2 МБ, здесь копится за несколько игр.
const MAX_FILE: u64 = 8 * 1024 * 1024;
/// Распакованный кусок. Больше не бывает, а «бомба» здесь и остановится.
const MAX_UNPACKED: u64 = 4 * 1024 * 1024;
/// Папка не разрастётся, даже если номера игроков выдумывают.
const MAX_FILES: usize = 4_000;

/// Дописывает строки в `phone-<номер>.jsonl`. Имя файла собрано из числа, из сети в него ничего не попадает.
pub fn store(folder: &Path, seal: &Seal, player: Option<u32>, body: &[u8]) -> Result<(), StatusCode> {
    let packed = seal.open(body).ok_or(StatusCode::FORBIDDEN)?;
    let mut text = Vec::new();
    GzDecoder::new(&packed[..]).take(MAX_UNPACKED + 1).read_to_end(&mut text).map_err(|_| StatusCode::BAD_REQUEST)?;
    if text.len() as u64 > MAX_UNPACKED {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }
    let name = player.map_or("phone-unknown.jsonl".to_owned(), |player| format!("phone-{player}.jsonl"));
    let path = folder.join(name);
    if !path.exists() && std::fs::read_dir(folder).map_or(0, Iterator::count) >= MAX_FILES {
        return Err(StatusCode::INSUFFICIENT_STORAGE);
    }
    let lines = only_json(&text);
    Rolling::new(path, MAX_FILE).append(&lines).map_err(|error| {
        journal::error(Part::Server, "log_not_saved", "Журнал телефона не записался", &[("why", &error)]);
        StatusCode::INTERNAL_SERVER_ERROR
    })
}

/// Строки, которые не JSON, в журнал не попадают: его потом читает программа.
fn only_json(text: &[u8]) -> Vec<u8> {
    text.split(|byte| *byte == b'\n')
        .filter(|line| serde_json::from_slice::<serde_json::Map<String, serde_json::Value>>(line).is_ok())
        .flat_map(|line| line.iter().copied().chain([b'\n']))
        .collect()
}
