use std::fmt;
use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom};
use std::path::Path;
use std::time::Duration;

use sha2::{Digest, Sha256};
use tokio::io::AsyncWriteExt;
use tokio::time::timeout;

use super::release::{self, Release};
use crate::web;

const MAX_PROGRAM: u64 = 400 * 1024 * 1024;
const SILENCE: Duration = Duration::from_secs(30);
const SHOW_EVERY: u64 = 512 * 1024;

/// Почему обновление не встало.
#[derive(Debug)]
pub enum Trouble {
    Network(String),
    WrongFile(&'static str),
    NoAccess,
    Other(io::Error),
}

impl Trouble {
    /// Что сказать человеку.
    pub fn advice(&self) -> &'static str {
        match self {
            Self::Network(_) => "Загрузка прервалась. Проверьте интернет.",
            Self::WrongFile(_) => "Файл не прошёл проверку. Осталась прежняя версия.",
            Self::NoAccess => "В папку программы нельзя записывать. Перенесите meshmap в другую папку.",
            Self::Other(_) => "Осталась прежняя версия. Подробности в журнале.",
        }
    }
}

impl fmt::Display for Trouble {
    fn fmt(&self, to: &mut fmt::Formatter) -> fmt::Result {
        match self {
            Self::Network(why) => to.write_str(why),
            Self::WrongFile(why) => to.write_str(why),
            Self::NoAccess => to.write_str("нет прав на папку программы"),
            Self::Other(error) => error.fmt(to),
        }
    }
}

impl From<io::Error> for Trouble {
    fn from(error: io::Error) -> Self {
        if error.kind() == io::ErrorKind::PermissionDenied { Self::NoAccess } else { Self::Other(error) }
    }
}

/// Скачивает программу и убеждается, что это она.
pub async fn download(release: &Release, draft: &Path, progress: impl Fn(u64)) -> Result<(), Trouble> {
    let sha256 = release.sha256.ok_or(Trouble::WrongFile("нет контрольной суммы"))?;
    if release.size > MAX_PROGRAM {
        return Err(Trouble::WrongFile("файл неожиданно большой"));
    }
    let failed = |error| Trouble::Network(web::explain(error));
    let url = release::check(release.url.clone()).map_err(Trouble::Network)?;
    let request = release::client().map_err(Trouble::Network)?.get(url).send();
    let answer = timeout(SILENCE, request).await.map_err(|_| silence())?;
    let mut answer = answer.and_then(|answer| answer.error_for_status()).map_err(failed)?;

    let mut file = tokio::fs::File::create(draft).await?;
    let mut sum = Sha256::new();
    let (mut done, mut shown) = (0, 0);
    while let Some(chunk) = timeout(SILENCE, answer.chunk()).await.map_err(|_| silence())?.map_err(failed)? {
        done += chunk.len() as u64;
        if done > release.size {
            break;
        }
        sum.update(&chunk);
        file.write_all(&chunk).await?;
        if done - shown > SHOW_EVERY {
            shown = done;
            progress(done);
        }
    }
    file.sync_all().await?;
    if done != release.size {
        return Err(Trouble::WrongFile("размер не тот"));
    }
    if sum.finalize()[..] != sha256 {
        return Err(Trouble::WrongFile("контрольная сумма не та"));
    }
    if !is_program(draft)? {
        return Err(Trouble::WrongFile("это не программа для Windows"));
    }
    Ok(())
}

fn silence() -> Trouble {
    Trouble::Network("сервер замолчал".into())
}

/// Программа Windows начинается с `MZ`, а по адресу из байта 0x3C стоит `PE`.
fn is_program(path: &Path) -> io::Result<bool> {
    let mut start = Vec::new();
    let mut file = File::open(path)?;
    file.by_ref().take(64).read_to_end(&mut start)?;
    if start.len() < 64 || !start.starts_with(b"MZ") {
        return Ok(false);
    }
    let at = u32::from_le_bytes([start[60], start[61], start[62], start[63]]);
    file.seek(SeekFrom::Start(at.into()))?;
    let mut mark = Vec::new();
    file.take(4).read_to_end(&mut mark)?;
    Ok(mark == b"PE\0\0")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_windows_program_is_accepted() {
        let path = std::env::temp_dir().join(format!("meshmap-pe-{}", std::process::id()));
        let is_program_with = |bytes: &[u8]| {
            std::fs::write(&path, bytes).unwrap();
            is_program(&path).unwrap()
        };
        assert!(is_program(&std::env::current_exe().unwrap()).unwrap());
        assert!(!is_program_with(b"<html>"));
        assert!(!is_program_with(&[b"MZ".as_slice(), &[0; 80]].concat()));
        assert!(!is_program_with(&[b"MZ".as_slice(), &[0xFF; 80]].concat()));
        std::fs::remove_file(path).unwrap();
    }
}
