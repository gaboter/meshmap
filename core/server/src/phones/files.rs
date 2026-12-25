use std::io;
use std::path::PathBuf;
use std::time::Duration;

use axum::body::{Body, Bytes};
use axum::http::{header, StatusCode};
use axum::response::{IntoResponse, Response};
use tokio::fs::File;
use tokio::io::AsyncReadExt;
use tokio::sync::{mpsc, OwnedSemaphorePermit};
use tokio::time::timeout;

use crate::seal::{sealed_size, Seal, PART_BYTES};

/// Скольким телефонам файлы уходят одновременно. Остальные зайдут позже.
pub const AT_ONCE: usize = 32;
/// Дольше одну часть забирает только тот, кто уже пропал.
const PART_WITHIN: Duration = Duration::from_secs(120);

/// Отдаёт файл запечатанным по частям: в памяти одна часть, а не вся карта.
pub async fn send(path: PathBuf, seal: Seal, place: OwnedSemaphorePermit, count: impl Fn(usize) + Send + Sync + 'static) -> Response {
    let Ok(file) = File::open(&path).await else { return StatusCode::NOT_FOUND.into_response() };
    let Ok(size) = file.metadata().await.map(|file| file.len()) else { return StatusCode::NOT_FOUND.into_response() };
    let (parts, body) = mpsc::channel(1);
    tokio::spawn(async move {
        let _place = place;
        if let Err(error) = seal_parts(file, size, &seal, &parts, count).await {
            let _ = parts.send(Err(error)).await;
        }
    });
    let body = futures_util::stream::unfold(body, |mut body| async { body.recv().await.map(|part| (part, body)) });
    let headers = [(header::CONTENT_TYPE, "application/octet-stream".to_owned()), (header::CONTENT_LENGTH, sealed_size(size).to_string())];
    (headers, Body::from_stream(body)).into_response()
}

async fn seal_parts(mut file: File, size: u64, seal: &Seal, parts: &mpsc::Sender<io::Result<Bytes>>, count_bytes: impl Fn(usize)) -> io::Result<()> {
    let count = size.div_ceil(PART_BYTES as u64).max(1);
    let mut left = size;
    for number in 0..count {
        let mut part = vec![0; left.min(PART_BYTES as u64) as usize];
        file.read_exact(&mut part).await?;
        left -= part.len() as u64;
        let sealed = Bytes::from(seal.close_part(number as u32, number + 1 == count, &part));
        count_bytes(sealed.len());
        match timeout(PART_WITHIN, parts.send(Ok(sealed))).await {
            Ok(Ok(())) => {}
            // Телефон ушёл или завис.
            _ => return Err(io::ErrorKind::TimedOut.into()),
        }
    }
    Ok(())
}
