use std::collections::BTreeSet;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use serde::Serialize;

use crate::maps::SharedMap;
use crate::seal::Seal;

/// Письмо сервера телефону.
#[derive(Serialize)]
#[serde(tag = "type", rename_all = "camelCase")]
pub enum Letter<'a> {
    Status { phones: &'a BTreeSet<u32> },
    Maps { maps: &'a [SharedMap] },
}

impl Letter<'_> {
    /// Готовое сообщение WebSocket.
    pub fn sealed(&self, seal: &Seal) -> String {
        let sealed = seal.close(&serde_json::to_vec(self).expect("строки и числа всегда становятся JSON"));
        serde_json::json!({ "sealed": STANDARD.encode(sealed) }).to_string()
    }
}
