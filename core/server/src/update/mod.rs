//! Обновление самой программы. Проверяет и ставит его только человек, сама она ничего не ищет.
//!
//! Новая версия скачивается, сверяется с контрольной суммой, встаёт на место прежней и запускается.
//! Дальше она ждёт, пока прежняя закроется, и продолжает её работу с той же страницей.

mod download;
mod release;
mod swap;

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use serde::Serialize;
use tokio::sync::{watch, Notify};
use tokio_util::sync::CancellationToken;

use crate::journal::{self, Part};
use download::Trouble;
use release::Release;
use swap::Swap;
pub use swap::{wait_for_previous, UPDATED};

const DRAFT: &str = "update.exe.part";

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "phase", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Phase {
    /// Ещё не проверяли.
    Idle,
    Latest,
    /// Проверить не удалось.
    Unchecked,
    /// `can_check`: у файла есть контрольная сумма. Без неё не ставим.
    Found { version: String, size: u64, can_check: bool },
    Downloading { version: String, done: u64, total: u64 },
    Restarting,
    Failed { why: &'static str },
}

pub struct Update {
    folder: PathBuf,
    now: Mutex<Now>,
    changes: watch::Sender<()>,
    replaced: Notify,
}

struct Now {
    phase: Phase,
    found: Option<Release>,
    /// Останавливает загрузку. `None`: сейчас ничего не ставится.
    running: Option<CancellationToken>,
}

impl Update {
    pub fn new(folder: PathBuf) -> Arc<Self> {
        let now = Mutex::new(Now { phase: Phase::Idle, found: None, running: None });
        Arc::new(Self { folder, now, changes: watch::channel(()).0, replaced: Notify::new() })
    }

    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    pub fn phase(&self) -> Phase {
        self.now.lock().unwrap().phase.clone()
    }

    pub async fn check(&self) -> Phase {
        if self.now.lock().unwrap().running.is_none() {
            let latest = release::latest().await;
            let mut now = self.now.lock().unwrap();
            // Пока ждали ответа, установку могли начать в другой вкладке.
            if now.running.is_none() {
                (now.phase, now.found) = match latest {
                    Ok(Some(release)) if release.is_newer() => (found(&release), Some(release)),
                    Ok(_) => (Phase::Latest, None),
                    Err(why) => {
                        journal::warn(Part::App, "update_unchecked", "Обновление не проверилось", &[("why", &why)]);
                        (Phase::Unchecked, None)
                    }
                };
            }
        }
        self.changes.send_replace(());
        self.phase()
    }

    /// Ставит найденную версию. `address`: страница, которую новая программа откроет на том же месте.
    pub fn install(self: &Arc<Self>, address: Arc<str>) {
        let mut now = self.now.lock().unwrap();
        let Some(release) = now.found.clone().filter(|_| now.running.is_none()) else { return };
        let running = CancellationToken::new();
        now.running = Some(running.clone());
        now.phase = Phase::Downloading { version: release.version(), done: 0, total: release.size };
        drop(now);
        self.changes.send_replace(());
        tokio::spawn(self.clone().work(release, address, running));
    }

    /// Прерывает загрузку. Начатую замену программы уже не останавливает.
    pub fn cancel(&self) {
        if let Some(running) = &self.now.lock().unwrap().running {
            running.cancel();
        }
    }

    /// Ждёт, пока новая программа не встанет на место и не запустится: этой пора закрываться.
    pub async fn replaced(&self) {
        self.replaced.notified().await;
    }

    async fn work(self: Arc<Self>, release: Release, address: Arc<str>, running: CancellationToken) {
        let draft = self.folder.join(DRAFT);
        let done = match running.run_until_cancelled(self.download(&release, &draft)).await {
            Some(Ok(())) => self.replace(&draft, &address).await.map(|()| true),
            Some(Err(trouble)) => Err(trouble),
            None => Ok(false),
        };
        let _ = std::fs::remove_file(&draft);
        let phase = match done {
            Ok(true) => {
                journal::info(Part::App, "update_ready", "Новая версия на месте", &[("version", &release.version())]);
                return self.replaced.notify_one();
            }
            Ok(false) => found(&release),
            Err(trouble) => {
                journal::error(Part::App, "update_failed", "Обновление не установилось", &[("why", &trouble)]);
                Phase::Failed { why: trouble.advice() }
            }
        };
        self.now.lock().unwrap().running = None;
        self.turn(phase);
    }

    async fn download(&self, release: &Release, draft: &Path) -> Result<(), Trouble> {
        // Лучше узнать о запрете сразу, чем после загрузки.
        Swap::here()?.probe()?;
        let progress = |done| self.turn(Phase::Downloading { version: release.version(), done, total: release.size });
        download::download(release, draft, progress).await
    }

    async fn replace(&self, draft: &Path, address: &str) -> Result<(), Trouble> {
        self.turn(Phase::Restarting);
        let swap = Swap::here()?;
        swap.replace(draft)?;
        let launched = swap.launch(address).await;
        if launched.is_err() {
            swap.roll_back()?;
        }
        Ok(launched?)
    }

    fn turn(&self, phase: Phase) {
        self.now.lock().unwrap().phase = phase;
        self.changes.send_replace(());
    }
}

fn found(release: &Release) -> Phase {
    Phase::Found { version: release.version(), size: release.size, can_check: release.sha256.is_some() }
}

/// Убирает то, что осталось от прошлого обновления.
pub fn clean_up(folder: &Path) {
    let _ = std::fs::remove_file(folder.join(DRAFT));
    if let Ok(swap) = Swap::here() {
        swap.clean_up();
    }
}
