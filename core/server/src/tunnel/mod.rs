//! Доступ по ссылке через xTunnel.
//!
//! Программу xTunnel скачиваем с её сайта, только когда человек сам вставил свой ключ.
//! Команды описаны на <https://xtunnel.ru/docs/commands>.

mod client;
mod detour;
mod download;

use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use serde::Serialize;
use tokio::sync::{watch, Notify};
use tokio::time::{interval, sleep, timeout};
use tokio_util::sync::CancellationToken;

use crate::clock::unix_ms;
use crate::journal::{self, Part};
use crate::phones::Phones;
use crate::settings::Settings;
use crate::system::{secret, today};
use client::{Client, Trouble};
use detour::Detour;

const CHECK_EVERY: Duration = Duration::from_secs(30);
/// Столько проверок подряд должно не удаться, чтобы считать туннель упавшим.
const MISSES: u32 = 3;
const FIRST_PAUSE: Duration = Duration::from_secs(5);
const LONGEST_PAUSE: Duration = Duration::from_secs(60);
const COUNT_EVERY: Duration = Duration::from_secs(10);
const MAX_KEY: usize = 512;

#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(tag = "phase", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Phase {
    Off,
    Downloading { done: u64, total: u64 },
    Connecting,
    /// `delay`: ответ через интернет, мс.
    Working { delay: u64 },
    /// Повторим сами в `retry_at`.
    Broken { retry_at: u64, last_ok: Option<u64> },
    BadKey,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TunnelView {
    #[serde(flatten)]
    phase: Phase,
    key_saved: bool,
    phones: usize,
    today: u64,
}

pub struct Tunnel {
    settings: Arc<Settings>,
    phones: Arc<Phones>,
    folder: PathBuf,
    now: Mutex<Now>,
    changes: watch::Sender<()>,
    hurry: Notify,
}

struct Now {
    phase: Phase,
    address: Option<String>,
    last_ok: Option<u64>,
    /// Останавливает нынешнюю работу. `None`: туннель выключен.
    running: Option<CancellationToken>,
}

impl Tunnel {
    pub fn new(folder: PathBuf, settings: Arc<Settings>, phones: Arc<Phones>) -> Arc<Self> {
        let now = Mutex::new(Now { phase: Phase::Off, address: None, last_ok: None, running: None });
        let tunnel = Arc::new(Self { settings, phones, folder, now, changes: watch::channel(()).0, hurry: Notify::new() });
        tokio::spawn(tunnel.clone().count_traffic());
        tunnel
    }

    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    pub fn is_on(&self) -> bool {
        self.now.lock().unwrap().running.is_some()
    }

    /// Включён, но внешнего адреса пока нет.
    pub fn is_rising(&self) -> bool {
        let now = self.now.lock().unwrap();
        now.running.is_some() && now.address.is_none() && now.phase != Phase::BadKey
    }

    /// Адрес, который уже проверен снаружи.
    pub fn address(&self) -> Option<String> {
        self.now.lock().unwrap().address.clone()
    }

    pub fn view(&self) -> TunnelView {
        let settings = self.settings.get();
        TunnelView {
            phase: self.now.lock().unwrap().phase,
            key_saved: settings.tunnel_key.is_some(),
            phones: self.phones.by_link(),
            today: if settings.tunnel_day == today() { settings.tunnel_bytes } else { 0 },
        }
    }

    /// Запоминает новый ключ. `false`: это точно не ключ или Windows не смогла его закрыть.
    pub fn save_key(&self, key: &str) -> bool {
        let key = key.trim();
        // Ключ уходит в командную строку: пробелов и дефиса впереди там быть не должно.
        if key.is_empty() || key.len() > MAX_KEY || key.starts_with('-') || !key.chars().all(|sign| sign.is_ascii_graphic()) {
            return false;
        }
        let Some(sealed) = secret::protect(key.as_bytes()) else { return false };
        self.settings.change(|values| {
            values.tunnel_key = Some(STANDARD.encode(sealed));
            values.tunnel_registered = false;
        });
        true
    }

    pub fn forget_key(&self) {
        self.stop();
        self.settings.change(|values| {
            values.tunnel_key = None;
            values.tunnel_on = false;
        });
        self.changes.send_replace(());
    }

    /// Начинает туннель к порту телефонов. Без сохранённого ключа ничего не делает.
    pub fn start(self: &Arc<Self>, port: u16) {
        let Some(key) = self.key() else { return };
        let running = CancellationToken::new();
        {
            let mut now = self.now.lock().unwrap();
            if now.running.is_some() {
                return;
            }
            now.running = Some(running.clone());
            now.phase = Phase::Connecting;
        }
        self.changes.send_replace(());
        tokio::spawn(running.run_until_cancelled_owned(self.clone().work(port, key)));
    }

    pub fn stop(&self) {
        let mut now = self.now.lock().unwrap();
        if let Some(running) = now.running.take() {
            running.cancel();
            journal::info(Part::Server, "tunnel_off", "Доступ по ссылке выключен", &[]);
        }
        now.phase = Phase::Off;
        now.address = None;
        drop(now);
        self.changes.send_replace(());
    }

    /// Не ждать следующей попытки или проверки.
    pub fn retry(&self) {
        self.hurry.notify_waiters();
    }

    fn key(&self) -> Option<String> {
        let sealed = STANDARD.decode(self.settings.get().tunnel_key?).ok()?;
        let key = secret::unprotect(&sealed).and_then(|key| String::from_utf8(key).ok());
        if key.is_none() {
            journal::warn(Part::Server, "tunnel_key_lost", "Windows не открыла сохранённый ключ xTunnel", &[]);
        }
        key
    }

    async fn work(self: Arc<Self>, port: u16, key: String) {
        let mut pause = FIRST_PAUSE;
        loop {
            let started = unix_ms();
            let trouble = match self.connect(port, &key).await {
                Ok(never) => match never {},
                Err(trouble) => trouble,
            };
            let worked = self.now.lock().unwrap().last_ok.is_some_and(|at| at >= started);
            journal::warn(Part::Server, "tunnel_broken", "Доступ по ссылке прервался", &[("why", &trouble.explain(&key))]);
            if trouble.is_bad_key() {
                self.settings.change(|values| values.tunnel_registered = false);
                self.turn(Phase::BadKey, None);
                self.hurry.notified().await;
                continue;
            }
            pause = if worked { FIRST_PAUSE } else { (pause * 2).min(LONGEST_PAUSE) };
            let last_ok = self.now.lock().unwrap().last_ok;
            // Прежний адрес из кода не убираем: туннель часто возвращается на него же.
            self.turn(Phase::Broken { retry_at: unix_ms() + pause.as_millis() as u64, last_ok }, self.address());
            let _ = timeout(pause, self.hurry.notified()).await;
        }
    }

    /// Держит туннель, пока он работает. Возвращается только с причиной обрыва.
    async fn connect(&self, port: u16, key: &str) -> Result<std::convert::Infallible, Trouble> {
        let program = download::program(&self.folder, |done, total| self.turn(Phase::Downloading { done, total }, None)).await?;
        self.turn(Phase::Connecting, self.address());
        let detour = Detour::open().await?;
        if !self.settings.get().tunnel_registered {
            client::register(&program, key, &detour).await?;
            self.settings.change(|values| values.tunnel_registered = true);
        }
        let mut client = Client::start(&program, port, &detour).await?;
        let mut misses = 0;
        loop {
            match client.check().await {
                Ok(delay) => {
                    misses = 0;
                    if !matches!(self.now.lock().unwrap().phase, Phase::Working { .. }) {
                        journal::info(Part::Server, "tunnel_on", "Доступ по ссылке работает", &[("delay", &delay)]);
                    }
                    self.now.lock().unwrap().last_ok = Some(unix_ms());
                    self.turn(Phase::Working { delay }, Some(client.address.clone()));
                }
                Err(trouble) => {
                    misses += 1;
                    if misses >= MISSES {
                        return Err(trouble);
                    }
                }
            }
            let pause = if misses > 0 { FIRST_PAUSE } else { CHECK_EVERY };
            tokio::select! {
                trouble = client.end() => return Err(trouble),
                _ = sleep(pause) => {}
                _ = self.hurry.notified() => {}
            }
        }
    }

    fn turn(&self, phase: Phase, address: Option<String>) {
        let mut now = self.now.lock().unwrap();
        // Работу могли остановить, пока она заканчивала шаг.
        if now.running.is_some() {
            now.phase = phase;
            now.address = address;
            drop(now);
            self.changes.send_replace(());
        }
    }

    /// У бесплатного xTunnel есть дневной предел, а сам сервис расход не сообщает.
    async fn count_traffic(self: Arc<Self>) {
        let mut ticks = interval(COUNT_EVERY);
        let mut counted = 0;
        loop {
            ticks.tick().await;
            let total = self.phones.traffic().by_link;
            if total == counted {
                continue;
            }
            self.settings.change(|values| {
                if values.tunnel_day != today() {
                    (values.tunnel_day, values.tunnel_bytes) = (today(), 0);
                }
                values.tunnel_bytes += total - counted;
            });
            counted = total;
            self.changes.send_replace(());
        }
    }
}
