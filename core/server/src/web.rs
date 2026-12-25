//! Общее для всех запросов наружу.

use std::error::Error;

/// Клиент называет программу, а не человека: карты и поиск просят представляться.
pub fn client() -> reqwest::ClientBuilder {
    reqwest::Client::builder().user_agent(concat!("meshmap/", env!("CARGO_PKG_VERSION")))
}

/// Причина без адреса: в адресе может быть то, что человек искал.
pub fn explain(error: reqwest::Error) -> String {
    let error = error.without_url();
    let mut deepest: &dyn Error = &error;
    while let Some(source) = deepest.source() {
        deepest = source;
    }
    deepest.to_string()
}
