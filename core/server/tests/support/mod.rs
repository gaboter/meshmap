#![allow(dead_code)]

pub mod phone;

use std::net::{IpAddr, Ipv4Addr};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU16, AtomicU32, Ordering};
use std::sync::Arc;
use std::time::Duration;

use meshmap_engine::Event;
use meshmap_server::app::{App, Config, Ports};
use phone::Phone;

/// Сервер в своей папке, доступный только этому компьютеру. Папка исчезает вместе с ним.
pub struct Server {
    pub app: Arc<App>,
    pub folder: PathBuf,
}

/// Свой запас портов каждому серверу: остановленный должен вернуться на прежний, а не найти там соседа.
fn own_ports() -> u16 {
    static NEXT: AtomicU16 = AtomicU16::new(40000);
    NEXT.fetch_add(100, Ordering::Relaxed)
}

impl Server {
    pub async fn new() -> Self {
        static LAST: AtomicU32 = AtomicU32::new(0);
        let number = LAST.fetch_add(1, Ordering::Relaxed);
        let folder = std::env::temp_dir().join(format!("meshmap-test-{}-{number}", std::process::id()));
        // Windows повторяет номера процессов, и там может лежать папка прошлого запуска.
        let _ = std::fs::remove_dir_all(&folder);
        Self::open(folder).await
    }

    pub async fn open(folder: PathBuf) -> Self {
        let config = Config { folder: folder.clone(), host: IpAddr::V4(Ipv4Addr::LOCALHOST), ports: Ports { page: 0, phones: own_ports() }, autostart: false };
        Self { app: App::start(config).await.unwrap(), folder }
    }

    pub async fn with_squad() -> Self {
        let server = Self::new().await;
        server.app.create_squad("Полигон", "Штаб").await.unwrap();
        // Снимок состояния приходит чуть позже ответа.
        until("ссылка готова", || server.app.link().is_some()).await;
        server
    }

    pub fn link(&self) -> String {
        self.app.link().unwrap()
    }

    /// Телефон, который вошёл по ссылке и уже на связи.
    pub async fn phone(&self, callsign: &str) -> Phone {
        let mut phone = Phone::new(callsign);
        phone.event(Event::JoinSquad { code: self.link() });
        assert!(phone.connect().await);
        phone.talk(Duration::from_millis(300)).await;
        phone
    }

    pub fn address(&self) -> String {
        format!("http://127.0.0.1:{}", self.app.door.port().unwrap())
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        self.app.door.close();
        let _ = std::fs::remove_dir_all(&self.folder);
    }
}

/// Ждёт, пока условие не выполнится, но не дольше нескольких секунд.
pub async fn until(what: &str, mut ready: impl FnMut() -> bool) {
    for _ in 0..100 {
        if ready() {
            return;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("не дождались: {what}");
}
