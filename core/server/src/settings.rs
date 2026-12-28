//! То, что программа помнит между запусками. Игры лежат отдельно, в базе ядра.

use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use meshmap_crypto::random_bytes;
use serde::{Deserialize, Serialize};

use crate::journal::{self, Part};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Values {
    /// Ключ сервера в Base64. Создаётся один раз: по нему телефоны узнают этот компьютер.
    server_key: String,
    /// Сервер работал, когда программу закрыла не рука человека: сбой или выключение компьютера.
    pub running: bool,
    pub keep_awake: bool,
    pub tunnel_on: bool,
    /// Ключ xTunnel, закрытый средствами Windows.
    pub tunnel_key: Option<String>,
    /// Ключ уже привязан к этому компьютеру, повторять это незачем.
    pub tunnel_registered: bool,
    /// Сколько байт прошло через туннель в день `tunnel_day`.
    pub tunnel_bytes: u64,
    pub tunnel_day: u32,
    /// С какого адреса начинается ссылка, которую отряд уже получил. По номерам игр.
    pub links: BTreeMap<i64, String>,
    /// Поиск мест. Адрес можно заменить на свой сервер Nominatim.
    pub search_url: String,
}

impl Default for Values {
    fn default() -> Self {
        Self {
            server_key: STANDARD.encode(random_bytes::<32>()),
            running: false,
            keep_awake: true,
            tunnel_on: false,
            tunnel_key: None,
            tunnel_registered: false,
            tunnel_bytes: 0,
            tunnel_day: 0,
            links: BTreeMap::new(),
            search_url: "https://nominatim.openstreetmap.org/search".into(),
        }
    }
}

pub struct Settings {
    path: PathBuf,
    server_key: [u8; 32],
    values: Mutex<Values>,
}

impl Settings {
    pub fn open(path: PathBuf) -> io::Result<Self> {
        let mut values = match fs::read(&path) {
            Ok(bytes) => serde_json::from_slice(&bytes).unwrap_or_else(|error| {
                journal::error(Part::App, "settings_broken", "Настройки не прочитались, начинаем с чистых", &[("why", &error)]);
                Values::default()
            }),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Values::default(),
            Err(error) => return Err(error),
        };
        let server_key = read_key(&values.server_key).unwrap_or_else(random_bytes);
        values.server_key = STANDARD.encode(server_key);
        write_whole(&path, &serde_json::to_vec_pretty(&values)?)?;
        Ok(Self { path, server_key, values: Mutex::new(values) })
    }

    pub fn get(&self) -> Values {
        self.values.lock().unwrap().clone()
    }

    pub fn change(&self, edit: impl FnOnce(&mut Values)) {
        let mut values = self.values.lock().unwrap();
        edit(&mut values);
        let saved = serde_json::to_vec_pretty(&*values).map_err(io::Error::from).and_then(|bytes| write_whole(&self.path, &bytes));
        if let Err(error) = saved {
            journal::error(Part::App, "settings_not_saved", "Настройки не записались", &[("why", &error)]);
        }
    }

    pub fn server_key(&self) -> &[u8; 32] {
        &self.server_key
    }
}

fn read_key(text: &str) -> Option<[u8; 32]> {
    STANDARD.decode(text).ok()?.try_into().ok()
}

/// Пишет рядом и подменяет: выключенный посреди записи компьютер не оставит половину файла.
pub fn write_whole(path: &Path, bytes: &[u8]) -> io::Result<()> {
    if let Some(folder) = path.parent() {
        fs::create_dir_all(folder)?;
    }
    let draft = path.with_extension("tmp");
    fs::write(&draft, bytes)?;
    fs::rename(&draft, path)
}
