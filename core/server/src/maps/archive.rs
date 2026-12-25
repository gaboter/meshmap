use std::borrow::Cow;
use std::collections::HashMap;
use std::fs::File;
use std::io::{Cursor, Read, Write};
use std::path::Path;

use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use super::{NotAMap, Result};

const MAX_KML: u64 = 64 * 1024 * 1024;
/// Всего из одного архива. «Бомба» упрётся сюда, а не в место на диске.
const MAX_UNPACKED: u64 = 500 * 1024 * 1024;
const MAX_FILES: usize = 20_000;

/// KMZ: архив, в котором лежит KML и картинки к нему.
///
/// На диск из него ничего не распаковывается под своим именем, поэтому выйти из папки ему нечем.
pub struct Archive {
    zip: ZipArchive<File>,
    left: u64,
}

impl Archive {
    pub fn open(path: &Path) -> Result<Self> {
        let zip = ZipArchive::new(File::open(path)?).map_err(|_| NotAMap::new("Архив KMZ испорчен."))?;
        if zip.len() > MAX_FILES {
            return Err(NotAMap::new("В архиве слишком много файлов."));
        }
        Ok(Self { zip, left: MAX_UNPACKED })
    }

    /// Главный KML лежит ближе всех к корню.
    pub fn main_kml(&mut self) -> Result<String> {
        let main = self
            .zip
            .file_names()
            .flatten()
            .filter(|name| name.to_lowercase().ends_with(".kml"))
            .min_by_key(|name| (name.matches('/').count(), name.len()))
            .map(Cow::into_owned)
            .ok_or_else(|| NotAMap::new("В архиве нет карты KML."))?;
        let bytes = self.read(&main, MAX_KML)?.ok_or_else(|| NotAMap::new("В архиве нет карты KML."))?;
        Ok(String::from_utf8_lossy(&bytes).trim_start_matches('\u{feff}').to_owned())
    }

    /// Файл, на который ссылается KML. `None`: в архиве такого нет.
    pub fn picture(&mut self, href: &str) -> Result<Option<Vec<u8>>> {
        let wanted = plain_name(href);
        let found = self.zip.file_names().flatten().find(|name| plain_name(name) == wanted).map(Cow::into_owned);
        found.map_or(Ok(None), |name| self.read(&name, MAX_UNPACKED))
    }

    /// Размеру из оглавления архива верить нельзя, поэтому считаем то, что распаковалось на самом деле.
    fn read(&mut self, name: &str, limit: u64) -> Result<Option<Vec<u8>>> {
        let Ok(file) = self.zip.by_name(name) else { return Ok(None) };
        let limit = limit.min(self.left);
        let mut bytes = Vec::new();
        file.take(limit + 1).read_to_end(&mut bytes)?;
        if bytes.len() as u64 > limit {
            return Err(NotAMap::new("Карта слишком большая: распакованная она больше 500 МБ."));
        }
        self.left -= bytes.len() as u64;
        Ok(Some(bytes))
    }
}

fn plain_name(name: &str) -> String {
    name.replace('\\', "/").trim_start_matches("./").to_lowercase()
}

/// Собирает KMZ. Картинки уже сжаты, поэтому кладутся как есть.
pub fn pack(kml: &str, pictures: &HashMap<String, Vec<u8>>) -> Result<Vec<u8>> {
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    let mut put = |name: &str, bytes: &[u8], method| -> std::io::Result<()> {
        zip.start_file(name, SimpleFileOptions::default().compression_method(method)).map_err(std::io::Error::other)?;
        zip.write_all(bytes)
    };
    put("doc.kml", kml.as_bytes(), CompressionMethod::Deflated)?;
    for (name, bytes) in pictures {
        put(&format!("files/{name}"), bytes, CompressionMethod::Stored)?;
    }
    Ok(zip.finish().map_err(std::io::Error::other)?.into_inner())
}
