use std::sync::Arc;

use axum::extract::{Request, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use meshmap_crypto::random_bytes;

/// Через страницу виден код отряда, поэтому без ключа она ничего не отдаёт.
/// Ключ новый при каждом запуске программы, прежний остаётся только после обновления.
pub struct PageKey(String);

const KEY: &str = "x-meshmap-key";

impl PageKey {
    #[allow(clippy::new_without_default)]
    pub fn new() -> Self {
        Self(random_bytes::<16>().iter().map(|byte| format!("{byte:02x}")).collect())
    }

    /// Ключ прежнего запуска: после обновления открытая страница продолжает работать с ним.
    pub fn again(text: &str) -> Option<Self> {
        (text.len() == 32 && text.bytes().all(|sign| sign.is_ascii_hexdigit())).then(|| Self(text.into()))
    }

    /// Адрес, по которому браузер откроет страницу вместе с ключом.
    pub fn address(&self, port: u16) -> String {
        format!("http://127.0.0.1:{port}/#{}", self.0)
    }

    /// Время сравнения не зависит от того, сколько букв совпало.
    fn is(&self, other: &str) -> bool {
        self.0.len() == other.len() && self.0.bytes().zip(other.bytes()).fold(0, |differs, (a, b)| differs | (a ^ b)) == 0
    }
}

/// Чужой сайт не должен достучаться до страницы ни напрямую, ни подменой имени в DNS.
pub async fn check_origin(State(port): State<u16>, request: Request, next: Next) -> Response {
    let headers = request.headers();
    let ours = |host: &str| host.strip_suffix(&format!(":{port}")).is_some_and(|name| name == "127.0.0.1" || name == "localhost");
    let host_is_ours = text(headers, "host").is_some_and(ours);
    let origin_is_ours = text(headers, "origin").is_none_or(|origin| origin.strip_prefix("http://").is_some_and(ours));
    let site_is_ours = text(headers, "sec-fetch-site").is_none_or(|site| matches!(site, "same-origin" | "none")) || is_opening(headers);
    if !(host_is_ours && origin_is_ours && site_is_ours) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let mut answer = next.run(request).await;
    let rules = "default-src 'self'; connect-src 'self' blob:; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; worker-src 'self' blob:; \
                 object-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    let headers = answer.headers_mut();
    headers.insert(header::CONTENT_SECURITY_POLICY, HeaderValue::from_static(rules));
    headers.insert(header::REFERRER_POLICY, HeaderValue::from_static("no-referrer"));
    headers.insert(header::X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff"));
    answer
}

pub async fn check_key(State(key): State<Arc<PageKey>>, request: Request, next: Next) -> Response {
    let headers = request.headers();
    let protocol = || text(headers, "sec-websocket-protocol")?.split(',').find_map(|name| name.trim().strip_prefix("key."));
    if text(headers, KEY).or_else(protocol).is_some_and(|given| key.is(given)) {
        next.run(request).await
    } else {
        StatusCode::UNAUTHORIZED.into_response()
    }
}

/// Человек перешёл по ссылке: браузер открывает саму страницу, а не тянет данные для чужой.
fn is_opening(headers: &HeaderMap) -> bool {
    text(headers, "sec-fetch-mode") == Some("navigate") && text(headers, "sec-fetch-dest") == Some("document")
}

fn text<'a>(headers: &'a HeaderMap, name: &str) -> Option<&'a str> {
    headers.get(name)?.to_str().ok()
}
