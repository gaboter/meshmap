//! Чтение PMTiles третьей версии: https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md

use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

use flate2::read::GzDecoder;

use super::{NotAMap, Result, TileFile};
use crate::tiles::{Area, MAX_TILE_BYTES};

const HEADER: usize = 127;
const MAX_DIRECTORY: u64 = 32 * 1024 * 1024;
/// Глубже каталоги по описанию формата не бывают.
const MAX_DEPTH: usize = 4;

struct Header {
    root: (u64, u64),
    leaves: u64,
    data: u64,
    packed_directories: bool,
    tile_type: u8,
    tiles: TileFile,
}

struct Entry {
    id: u64,
    offset: u64,
    length: u64,
    /// Сколько плиток подряд одинаковы. 0: это ссылка на следующий каталог.
    run: u64,
}

pub fn describe(path: &Path) -> Result<TileFile> {
    let header = read_header(&mut File::open(path)?).ok_or_else(|| NotAMap::new("Файл PMTiles испорчен или другой версии."))?;
    match header.tile_type {
        2..=4 => Ok(header.tiles),
        _ => Err(NotAMap::new("В этом PMTiles векторная карта, а нужна карта из картинок.")),
    }
}

pub fn tile(path: &Path, zoom: u8, x: u32, y: u32) -> Option<Vec<u8>> {
    let mut file = File::open(path).ok()?;
    let header = read_header(&mut file)?;
    let id = tile_id(zoom, x, y)?;
    let (mut offset, mut length) = header.root;
    for _ in 0..MAX_DEPTH {
        let entries = read_directory(&mut file, offset, length, header.packed_directories)?;
        let entry = &entries[entries.partition_point(|entry| entry.id <= id).checked_sub(1)?];
        if entry.run > 0 {
            let inside = id - entry.id < entry.run && entry.length <= MAX_TILE_BYTES as u64;
            return inside.then(|| read_at(&mut file, header.data.checked_add(entry.offset)?, entry.length)).flatten();
        }
        (offset, length) = (header.leaves.checked_add(entry.offset)?, entry.length);
    }
    None
}

fn read_header(file: &mut File) -> Option<Header> {
    let bytes = read_at(file, 0, HEADER as u64)?;
    if !bytes.starts_with(b"PMTiles\x03") {
        return None;
    }
    let long = |at: usize| u64::from_le_bytes(bytes[at..at + 8].try_into().unwrap());
    let degrees = |at: usize| f64::from(i32::from_le_bytes(bytes[at..at + 4].try_into().unwrap())) / 1e7;
    let bounds = Area { west: degrees(102), south: degrees(106), east: degrees(110), north: degrees(114) };
    Some(Header {
        root: (long(8), long(16)),
        leaves: long(40),
        data: long(56),
        packed_directories: match bytes[97] {
            1 => false,
            2 => true,
            _ => return None,
        },
        tile_type: bytes[99],
        tiles: TileFile { min_zoom: bytes[100], max_zoom: bytes[101], bounds: Some(bounds).filter(Area::is_valid) },
    })
}

fn read_directory(file: &mut File, offset: u64, length: u64, packed: bool) -> Option<Vec<Entry>> {
    let mut bytes = read_at(file, offset, Some(length).filter(|length| *length <= MAX_DIRECTORY)?)?;
    if packed {
        let mut plain = Vec::new();
        GzDecoder::new(&bytes[..]).take(MAX_DIRECTORY).read_to_end(&mut plain).ok()?;
        bytes = plain;
    }
    let mut input = &bytes[..];
    let count = varint(&mut input)? as usize;
    // Каждая запись занимает не меньше четырёх байт.
    if count > bytes.len() / 4 {
        return None;
    }
    let mut column = || (0..count).map(|_| varint(&mut input)).collect::<Option<Vec<_>>>();
    let (steps, runs, lengths, offsets) = (column()?, column()?, column()?, column()?);
    let mut entries: Vec<Entry> = Vec::with_capacity(count);
    for index in 0..count {
        let before = entries.last();
        entries.push(Entry {
            id: before.map_or(0, |before| before.id).checked_add(steps[index])?,
            run: runs[index],
            length: lengths[index],
            // Ноль: сразу за предыдущей.
            offset: match offsets[index] {
                0 => before?.offset.checked_add(before?.length)?,
                offset => offset - 1,
            },
        });
    }
    Some(entries)
}

fn read_at(file: &mut File, offset: u64, length: u64) -> Option<Vec<u8>> {
    file.seek(SeekFrom::Start(offset)).ok()?;
    let mut bytes = Vec::new();
    file.take(length).read_to_end(&mut bytes).ok()?;
    (bytes.len() as u64 == length).then_some(bytes)
}

fn varint(input: &mut &[u8]) -> Option<u64> {
    let mut value = 0;
    for shift in (0..64).step_by(7) {
        let (byte, rest) = input.split_first()?;
        *input = rest;
        value |= u64::from(byte & 0x7f) << shift;
        if byte & 0x80 == 0 {
            return Some(value);
        }
    }
    None
}

/// Номер плитки вдоль кривой Гильберта, считая все плитки более мелких масштабов.
fn tile_id(zoom: u8, x: u32, y: u32) -> Option<u64> {
    if zoom > 26 || x >= 1 << zoom || y >= 1 << zoom {
        return None;
    }
    let before = ((1u64 << (2 * zoom)) - 1) / 3;
    let (mut x, mut y, mut along) = (u64::from(x), u64::from(y), 0);
    let mut side = 1u64 << zoom >> 1;
    while side > 0 {
        let (right, down) = (u64::from(x & side > 0), u64::from(y & side > 0));
        along += side * side * ((3 * right) ^ down);
        if down == 0 {
            if right == 1 {
                (x, y) = ((side - 1).wrapping_sub(x), (side - 1).wrapping_sub(y));
            }
            (x, y) = (y, x);
        }
        side >>= 1;
    }
    Some(before + along)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tile_ids_match_the_specification() {
        for ((zoom, x, y), id) in [((0, 0, 0), 0), ((1, 0, 0), 1), ((1, 0, 1), 2), ((1, 1, 1), 3), ((1, 1, 0), 4), ((2, 0, 0), 5), ((12, 3423, 1763), 19_078_479)] {
            assert_eq!(tile_id(zoom, x, y), Some(id), "{zoom}/{x}/{y}");
        }
    }

    #[test]
    fn small_file_is_read() {
        // Одна плитка 0/0/0 из трёх байт, каталог без сжатия.
        let directory = [1, 0, 1, 3, 1];
        let mut file = b"PMTiles\x03".to_vec();
        for value in [127u64, 5, 0, 0, 0, 0, 132, 3, 1, 1, 1] {
            file.extend(value.to_le_bytes());
        }
        file.extend([1, 1, 1, 2, 0, 0]);
        for side in [28_0000000i32, 60_0000000, 29_0000000, 61_0000000] {
            file.extend(side.to_le_bytes());
        }
        file.resize(HEADER, 0);
        file.extend(directory);
        file.extend(b"png");
        let path = std::env::temp_dir().join(format!("meshmap-{}.pmtiles", std::process::id()));
        std::fs::write(&path, file).unwrap();
        assert_eq!(describe(&path).unwrap().bounds.unwrap().north, 61.0);
        assert_eq!(tile(&path, 0, 0, 0).as_deref(), Some(&b"png"[..]));
        assert_eq!(tile(&path, 1, 0, 0), None);
        std::fs::remove_file(path).unwrap();
    }
}
