use axum::http::{header, StatusCode, Uri};
use axum::response::{IntoResponse, Response};
use rust_embed::RustEmbed;

/// Файлы страницы. При отладке читаются с диска, в готовой программе лежат внутри неё.
#[derive(RustEmbed)]
#[folder = "web"]
#[exclude = "open.html"]
struct Assets;

pub async fn file(uri: Uri) -> Response {
    let path = match uri.path().trim_start_matches('/') {
        "" => "index.html",
        path => path,
    };
    let Some(file) = Assets::get(path) else { return StatusCode::NOT_FOUND.into_response() };
    // Программа обновилась, а порт прежний: браузер должен каждый раз спросить, не изменился ли файл.
    let headers = [(header::CONTENT_TYPE, kind_of(path)), (header::CACHE_CONTROL, "no-cache")];
    (headers, file.data).into_response()
}

fn kind_of(path: &str) -> &'static str {
    match path.rsplit_once('.').map(|(_, extension)| extension) {
        Some("html") => "text/html; charset=utf-8",
        Some("js" | "mjs") => "text/javascript; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("json") => "application/json",
        Some("svg") => "image/svg+xml",
        Some("png") => "image/png",
        Some("webp") => "image/webp",
        Some("ico") => "image/x-icon",
        Some("ttf") => "font/ttf",
        _ => "application/octet-stream",
    }
}
