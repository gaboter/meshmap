use std::borrow::Cow;
use std::fs;
use std::io::{self, Read};
use std::path::{Path, PathBuf};
use std::time::Duration;

use tokio::io::AsyncWriteExt;
use tokio::time::timeout;

use super::client::Trouble;
use crate::journal::{self, Part};
use crate::web;

/// Страница загрузки: <https://xtunnel.ru/download>. Контрольной суммы там нет, поэтому проверить нечем.
const ARCHIVE: &str = "https://dl.xtunnel.ru/v4.4.0/xtunnel-v4.4.0-win-x64.zip";
const PROGRAM: &str = "xtunnel.exe";
const MAX_ARCHIVE: u64 = 200 * 1024 * 1024;
const MAX_PROGRAM: u64 = 400 * 1024 * 1024;
const SILENCE: Duration = Duration::from_secs(30);

/// Вместо настоящего клиента можно подставить свою программу: так проверяют туннель без интернета.
pub const STAND_IN: &str = "MESHMAP_XTUNNEL";

/// Клиент xTunnel. Если его ещё нет, скачивает с официального сайта.
pub async fn program(folder: &Path, progress: impl Fn(u64, u64)) -> Result<PathBuf, Trouble> {
    if let Some(stand_in) = std::env::var_os(STAND_IN) {
        return Ok(stand_in.into());
    }
    let program = folder.join(PROGRAM);
    if program.exists() {
        return Ok(program);
    }
    fs::create_dir_all(folder)?;
    let archive = folder.join("xtunnel.zip.part");
    let downloaded = download(&archive, progress).await;
    let unpacked = match downloaded {
        Ok(()) => {
            let (from, to) = (archive.clone(), program.clone());
            tokio::task::spawn_blocking(move || unpack(&from, &to)).await.unwrap_or_else(|error| Err(io::Error::other(error)))
        }
        Err(trouble) => {
            let _ = fs::remove_file(&archive);
            return Err(trouble);
        }
    };
    let _ = fs::remove_file(&archive);
    unpacked?;
    journal::info(Part::Server, "xtunnel_ready", "Клиент xTunnel скачан", &[]);
    Ok(program)
}

async fn download(archive: &Path, progress: impl Fn(u64, u64)) -> Result<(), Trouble> {
    let failed = |error| Trouble::Other(web::explain(error));
    let client = web::client().connect_timeout(SILENCE).https_only(true).build().map_err(failed)?;
    let mut answer = client.get(ARCHIVE).send().await.and_then(|answer| answer.error_for_status()).map_err(failed)?;
    let total = answer.content_length().unwrap_or(0);
    let mut file = tokio::fs::File::create(archive).await?;
    let mut done = 0;
    let mut shown = 0;
    progress(0, total);
    loop {
        let chunk = timeout(SILENCE, answer.chunk()).await.map_err(|_| Trouble::Other("сайт xTunnel замолчал".into()))?;
        let Some(chunk) = chunk.map_err(failed)? else { break };
        done += chunk.len() as u64;
        if done > MAX_ARCHIVE {
            return Err(Trouble::Other("архив xTunnel неожиданно большой".into()));
        }
        file.write_all(&chunk).await?;
        if done - shown > 512 * 1024 {
            shown = done;
            progress(done, total);
        }
    }
    file.flush().await?;
    Ok(())
}

/// Из архива берём одну программу, всё остальное не нужно.
fn unpack(archive: &Path, program: &Path) -> io::Result<()> {
    let mut zip = zip::ZipArchive::new(fs::File::open(archive)?).map_err(io::Error::other)?;
    let name = zip.file_names().flatten().find(|name| name.rsplit('/').next() == Some(PROGRAM)).map(Cow::into_owned);
    let name = name.ok_or_else(|| io::Error::other("в архиве нет xtunnel.exe"))?;
    let draft = program.with_extension("part");
    let copied = io::copy(&mut zip.by_name(&name).map_err(io::Error::other)?.take(MAX_PROGRAM), &mut fs::File::create(&draft)?)?;
    if copied == MAX_PROGRAM {
        return Err(io::Error::other("xtunnel.exe неожиданно большой"));
    }
    fs::rename(draft, program)
}
