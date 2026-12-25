use std::io::{self, SeekFrom};
use std::path::PathBuf;
use std::time::Duration;

use axum::body::{Body, Bytes};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use tokio::fs::File;
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::sync::{mpsc, OwnedSemaphorePermit};
use tokio::time::timeout;

use crate::seal::{count_parts, sealed_size, Seal, PART_BYTES};

/// Скольким телефонам файлы уходят одновременно. Остальные зайдут позже.
pub const AT_ONCE: usize = 4;
/// Дольше одну часть забирает только тот, кто уже пропал.
const PART_WITHIN: Duration = Duration::from_secs(120);

/// Отдаёт файл запечатанным по частям, начиная с части `from`: в памяти одна часть, а не вся карта.
pub async fn send(path: PathBuf, from: u32, seal: Seal, place: OwnedSemaphorePermit, count: impl Fn(usize) + Send + Sync + 'static) -> Response {
    let Ok(mut file) = File::open(&path).await else { return StatusCode::NOT_FOUND.into_response() };
    let Ok(size) = file.metadata().await.map(|file| file.len()) else { return StatusCode::NOT_FOUND.into_response() };
    let skipped = u64::from(from) * PART_BYTES as u64;
    if from >= count_parts(size) {
        return StatusCode::RANGE_NOT_SATISFIABLE.into_response();
    }
    if file.seek(SeekFrom::Start(skipped)).await.is_err() {
        return StatusCode::INTERNAL_SERVER_ERROR.into_response();
    }
    let (parts, body) = mpsc::channel(1);
    tokio::spawn(async move {
        let _place = place;
        if let Err(error) = seal_parts(file, size, from, &seal, &parts, count).await {
            let _ = parts.send(Err(error)).await;
        }
    });
    let body = futures_util::stream::unfold(body, |mut body| async { body.recv().await.map(|part| (part, body)) });
    let headers = [(header::CONTENT_TYPE, "application/octet-stream".to_owned()), (header::CONTENT_LENGTH, sealed_size(size - skipped).to_string())];
    (headers, Body::from_stream(body)).into_response()
}

/// `file` уже стоит на начале части `from`.
async fn seal_parts(
    mut file: File,
    size: u64,
    from: u32,
    seal: &Seal,
    parts: &mpsc::Sender<io::Result<Bytes>>,
    count_bytes: impl Fn(usize),
) -> io::Result<()> {
    let count = count_parts(size);
    let mut left = size - u64::from(from) * PART_BYTES as u64;
    for number in from..count {
        let mut part = vec![0; left.min(PART_BYTES as u64) as usize];
        file.read_exact(&mut part).await?;
        left -= part.len() as u64;
        let sealed = Bytes::from(seal.close_part(number, number + 1 == count, &part));
        count_bytes(sealed.len());
        match timeout(PART_WITHIN, parts.send(Ok(sealed))).await {
            Ok(Ok(())) => {}
            // Телефон ушёл или завис.
            _ => return Err(io::ErrorKind::TimedOut.into()),
        }
    }
    Ok(())
}
