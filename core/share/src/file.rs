use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use meshmap_crypto::MapHash;
use sha2::{Digest, Sha256};

use crate::wire::PART_BYTES;

/// Файл, который раздаёт этот телефон. Открыт всё время, поэтому его удаление раздаче не мешает.
pub(crate) struct Source {
    file: File,
    bytes: u32,
}

impl Source {
    pub fn new(file: File, bytes: u32) -> Self {
        Self { file, bytes }
    }

    pub fn part(&self, part: u32) -> Option<Vec<u8>> {
        read_part(&self.file, part, self.bytes)
    }
}

/// Недокачанная карта. Если её бросили, файл удаляется.
pub(crate) struct Download {
    file: File,
    path: PathBuf,
    bytes: u32,
    have: Vec<bool>,
    left: usize,
    done: bool,
}

impl Download {
    pub fn create(path: &Path, bytes: u32) -> io::Result<Self> {
        let file = File::options().read(true).write(true).create(true).truncate(true).open(path)?;
        let parts = part_count(bytes) as usize;
        Ok(Self { file, path: path.to_owned(), bytes, have: vec![false; parts], left: parts, done: false })
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn part(&self, part: u32) -> Option<Vec<u8>> {
        self.has(part).then(|| read_part(&self.file, part, self.bytes))?
    }

    pub fn has(&self, part: u32) -> bool {
        self.have.get(part as usize).copied().unwrap_or(false)
    }

    pub fn missing(&self) -> impl Iterator<Item = u32> + '_ {
        (0..).zip(&self.have).filter(|(_, have)| !**have).map(|(part, _)| part)
    }

    pub fn write(&mut self, part: u32, data: &[u8]) -> io::Result<()> {
        if !self.has(part) {
            let mut file = &self.file;
            file.seek(SeekFrom::Start(offset(part)))?;
            file.write_all(data)?;
            self.have[part as usize] = true;
            self.left -= 1;
        }
        Ok(())
    }

    pub fn is_full(&self) -> bool {
        self.left == 0
    }

    pub fn progress(&self) -> f64 {
        1.0 - self.left as f64 / self.have.len() as f64
    }

    /// `false`: собрался не тот файл. Тогда качать его надо заново.
    pub fn finish(&mut self, map: &MapHash) -> io::Result<bool> {
        self.done = hash(&self.file)? == *map;
        if !self.done {
            self.have.fill(false);
            self.left = self.have.len();
        }
        Ok(self.done)
    }
}

impl Drop for Download {
    fn drop(&mut self) {
        if !self.done {
            // Не вышло: файл лишний, но никому не мешает.
            let _ = std::fs::remove_file(&self.path);
        }
    }
}

pub(crate) fn hash(mut file: &File) -> io::Result<MapHash> {
    file.seek(SeekFrom::Start(0))?;
    let mut hasher = Sha256::new();
    let mut buffer = vec![0; 64 * 1024];
    loop {
        match file.read(&mut buffer)? {
            0 => return Ok(hasher.finalize().into()),
            length => hasher.update(&buffer[..length]),
        }
    }
}

pub(crate) fn part_count(bytes: u32) -> u32 {
    bytes.div_ceil(PART_BYTES as u32)
}

/// Длина части. Короче остальных бывает только последняя.
pub(crate) fn part_len(part: u32, bytes: u32) -> usize {
    (u64::from(bytes).saturating_sub(offset(part))).min(PART_BYTES as u64) as usize
}

fn offset(part: u32) -> u64 {
    u64::from(part) * PART_BYTES as u64
}

fn read_part(mut file: &File, part: u32, bytes: u32) -> Option<Vec<u8>> {
    let mut data = vec![0; part_len(part, bytes)];
    file.seek(SeekFrom::Start(offset(part))).ok()?;
    file.read_exact(&mut data).ok()?;
    Some(data)
}
