use std::collections::BTreeSet;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use serde::Serialize;

use crate::maps::SentFile;
use crate::seal::Seal;

/// Письма сервера. По первому открытому письму телефон узнаёт свой сервер, поэтому `status` впереди.
#[derive(Serialize)]
#[serde(tag = "type", rename_all = "camelCase")]
enum Letter<'a> {
    Status { phones: &'a BTreeSet<u32> },
    Files { files: &'a [SentFile] },
}

/// Готовые сообщения WebSocket: кто подключён и какие карты можно скачать.
pub fn letters(seal: &Seal, phones: &BTreeSet<u32>, files: &[SentFile]) -> Vec<String> {
    [Letter::Status { phones }, Letter::Files { files }]
        .map(|letter| {
            let sealed = seal.close(&serde_json::to_vec(&letter).expect("строки и числа всегда становятся JSON"));
            serde_json::json!({ "sealed": STANDARD.encode(sealed) }).to_string()
        })
        .into()
}
