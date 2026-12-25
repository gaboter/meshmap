//! Журнал ошибок: по строке JSON на событие, формат из `docs/SERVER_PROTOCOL.md`.
//!
//! Один на всю программу, поэтому писать в него можно откуда угодно, даже из обработчика паники.
//! Координат, кодов отряда и ключей здесь быть не должно.

use std::collections::BTreeMap;
use std::fs::{self, File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};

use serde::Serialize;

use crate::clock::unix_ms;

const MAX_BYTES: u64 = 4 * 1024 * 1024;
/// Одинаковая беда каждую секунду не должна вытеснить из журнала всё остальное.
const REPEAT_MS: u64 = 10_000;

static JOURNAL: OnceLock<Mutex<Journal>> = OnceLock::new();

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Level {
    Info,
    Warn,
    Error,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Part {
    App,
    Core,
    Server,
    Screen,
    Maps,
}

type Data<'a> = &'a [(&'a str, &'a (dyn ToString + Sync))];

#[derive(Serialize)]
struct Line<'a> {
    at: u64,
    level: Level,
    part: Part,
    event: &'a str,
    text: String,
    #[serde(skip_serializing_if = "BTreeMap::is_empty")]
    data: BTreeMap<&'a str, String>,
}

struct Journal {
    file: Rolling,
    last: Option<(Part, String, u64)>,
    skipped: u32,
}

/// Начинает журнал в папке `logs`. До этого вызова записи просто пропадают.
pub fn open(logs: &Path) {
    let journal = Journal { file: Rolling::new(logs.join("server.jsonl"), MAX_BYTES), last: None, skipped: 0 };
    let _ = JOURNAL.set(Mutex::new(journal));
}

/// Паника остаётся в журнале, даже если окна с ошибкой никто не увидел.
pub fn catch_panics() {
    let default = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |panic| {
        let place = panic.location().map(|place| format!("{}:{}", place.file(), place.line())).unwrap_or_default();
        error(Part::App, "panic", "Программа споткнулась", &[("what", &panic.payload_as_str().unwrap_or("?")), ("where", &place)]);
        default(panic);
    }));
}

pub fn info(part: Part, event: &str, text: &str, data: Data) {
    write(Level::Info, part, event, text, data);
}

pub fn warn(part: Part, event: &str, text: &str, data: Data) {
    write(Level::Warn, part, event, text, data);
}

pub fn error(part: Part, event: &str, text: &str, data: Data) {
    write(Level::Error, part, event, text, data);
}

fn write(level: Level, part: Part, event: &str, text: &str, data: Data) {
    let Some(journal) = JOURNAL.get() else { return };
    let data = data.iter().map(|(name, value)| (*name, scrub(&value.to_string()))).collect();
    let line = Line { at: unix_ms(), level, part, event, text: scrub(text), data };
    // Отравленный замок не страшен: внутри только счётчики.
    journal.lock().unwrap_or_else(|broken| broken.into_inner()).append(line);
}

impl Journal {
    fn append(&mut self, mut line: Line) {
        let key = format!("{}/{}/{:?}", line.event, line.text, line.data);
        let repeated = self.last.as_ref().is_some_and(|(part, last, at)| {
            *part == line.part && *last == key && line.at.saturating_sub(*at) < REPEAT_MS
        });
        if repeated {
            self.skipped += 1;
            return;
        }
        if self.skipped > 0 {
            line.data.insert("skippedBefore", self.skipped.to_string());
        }
        self.skipped = 0;
        self.last = Some((line.part, key, line.at));
        if let Ok(mut text) = serde_json::to_vec(&line) {
            text.push(b'\n');
            // Диск полон или недоступен. Журнал не повод ронять сервер.
            let _ = self.file.append(&text);
        }
    }
}

/// Убирает то, по чему можно войти в отряд: код после решётки и сам код без ссылки.
fn scrub(text: &str) -> String {
    text.split_inclusive(char::is_whitespace)
        .map(|word| match word.find("/#").or_else(|| word.find("MESHMAP")).or_else(|| word.find('~')) {
            Some(at) if word.len() - at > 12 => format!("{}<скрыто> ", &word[..at]),
            _ => word.to_owned(),
        })
        .collect()
}

/// Файл, который не растёт бесконечно: заполнился, стал `.old`, начался новый.
pub struct Rolling {
    path: PathBuf,
    limit: u64,
}

impl Rolling {
    pub fn new(path: PathBuf, limit: u64) -> Self {
        Self { path, limit }
    }

    pub fn append(&self, bytes: &[u8]) -> io::Result<()> {
        if fs::metadata(&self.path).is_ok_and(|file| file.len() + bytes.len() as u64 > self.limit) {
            fs::rename(&self.path, self.path.with_extension("old.jsonl"))?;
        }
        self.open()?.write_all(bytes)
    }

    fn open(&self) -> io::Result<File> {
        if let Some(folder) = self.path.parent() {
            fs::create_dir_all(folder)?;
        }
        OpenOptions::new().create(true).append(true).open(&self.path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn code_never_gets_into_the_journal() {
        let code = "MESHMAP1:AAAABBBBCCCCDDDDEEEE~FFFF";
        for text in [format!("не открылось http://10.0.0.2:47800/#{code}"), code.to_owned(), format!("код {code} не подошёл")] {
            assert!(!scrub(&text).contains("AAAABBBB"), "{}", scrub(&text));
        }
        assert_eq!(scrub("обычный текст, 12%"), "обычный текст, 12%");
    }
}
