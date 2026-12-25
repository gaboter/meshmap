use std::collections::HashMap;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use meshmap_crypto::random_bytes;
use serde::{Deserialize, Serialize};
use tokio::sync::watch;

use super::archive::{self, Archive};
use super::drawing::{Drawing, GroundImage, Move, Place, TileFile};
use super::{kml, mbtiles, picture, pmtiles, NotAMap, Result};
use crate::clock::unix_ms;
use crate::journal::{self, Part};
use crate::settings::write_whole;
use crate::tiles::Area;

const CARD: &str = "map.json";
const THUMBNAIL: &str = "thumbnail.png";
/// Карта, пересобранная для отряда: подвинутая или сделанная из картинки.
const PACKED: &str = "packed.kmz";
const MAX_NAME: usize = 120;
/// Картинки читаются в память целиком.
const MAX_PICTURE: u64 = 200 * 1024 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
enum Kind {
    Kmz,
    Kml,
    Picture,
    Mbtiles,
    Pmtiles,
}

impl Kind {
    /// Узнаёт формат по содержимому: расширению верить нельзя.
    fn of(path: &Path) -> Result<Self> {
        let mut head = Vec::new();
        fs::File::open(path)?.take(512).read_to_end(&mut head)?;
        let text = String::from_utf8_lossy(&head);
        Ok(match &head[..] {
            [b'P', b'K', 3, 4, ..] => Self::Kmz,
            [0x89, b'P', b'N', b'G', ..] | [0xFF, 0xD8, 0xFF, ..] => Self::Picture,
            [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'E', b'B', b'P', ..] => Self::Picture,
            head if head.starts_with(b"SQLite format 3\0") => Self::Mbtiles,
            head if head.starts_with(b"PMTiles") => Self::Pmtiles,
            _ if text.trim_start_matches('\u{feff}').trim_start().starts_with('<') => Self::Kml,
            _ => return Err(NotAMap::new("Это не карта. Подойдут KMZ, KML, MBTiles, PMTiles, PNG и JPG.")),
        })
    }

    fn source(self) -> &'static str {
        match self {
            Self::Kmz => "source.kmz",
            Self::Kml => "source.kml",
            Self::Picture => "source.picture",
            Self::Mbtiles => "source.mbtiles",
            Self::Pmtiles => "source.pmtiles",
        }
    }

    fn extension(self) -> &'static str {
        match self {
            Self::Kmz | Self::Picture => "kmz",
            Self::Kml => "kml",
            Self::Mbtiles => "mbtiles",
            Self::Pmtiles => "pmtiles",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Card {
    id: String,
    name: String,
    kind: Kind,
    added_at: u64,
    bytes: u64,
    shown: bool,
    opacity: f32,
    shift: Move,
    sent: Option<Sent>,
    drawing: Drawing,
}

/// Карта, которую может скачать отряд одной игры. Другому отряду она не видна.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
struct Sent {
    game: i64,
    /// Новый при каждой отправке: по нему телефон понимает, что карту уже брал.
    id: String,
    file: String,
    bytes: u64,
    shift: Move,
}

/// Строка списка для телефонов.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SentFile {
    pub id: String,
    pub name: String,
    pub bytes: u64,
}

/// Карта в списке на странице. Содержимое страница берёт отдельно: оно бывает большим.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MapView {
    id: String,
    name: String,
    added_at: u64,
    bytes: u64,
    points: usize,
    shown: bool,
    opacity: f32,
    shift: Move,
    can_move: bool,
    can_send: bool,
    sent: bool,
    /// После отправки карту подвинули, у отряда она на прежнем месте.
    sent_outdated: bool,
    bounds: Option<Area>,
    tiles: Option<TileFile>,
}

/// Куда на карте положить картинку: середина и ширина в долях мира.
#[derive(Debug, Clone, Copy, Deserialize)]
pub struct Spot {
    pub lon: f64,
    pub lat: f64,
    pub span: f64,
}

pub struct Maps {
    folder: PathBuf,
    cards: Mutex<Vec<Card>>,
    changes: watch::Sender<()>,
}

impl Maps {
    pub fn open(folder: PathBuf) -> std::io::Result<Self> {
        fs::create_dir_all(&folder)?;
        let mut cards = Vec::new();
        for place in fs::read_dir(&folder)?.flatten() {
            let path = place.path();
            match fs::read(path.join(CARD)) {
                Ok(card) => match serde_json::from_slice::<Card>(&card) {
                    Ok(card) if place.file_name().to_str() == Some(&card.id) => cards.push(card),
                    // Файл человека цел, поэтому папку не трогаем.
                    _ => journal::error(Part::Maps, "map_unreadable", "Карта не читается", &[]),
                },
                // Программу закрыли посреди добавления карты.
                Err(_) if path.is_dir() => drop(fs::remove_dir_all(path)),
                Err(_) => drop(fs::remove_file(path)),
            }
        }
        cards.sort_by_key(|card| std::cmp::Reverse(card.added_at));
        Ok(Self { folder, cards: Mutex::new(cards), changes: watch::channel(()).0 })
    }

    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    /// `game`: открытая игра, от неё зависит, отправлена ли карта.
    pub fn list(&self, game: Option<i64>) -> Vec<MapView> {
        self.cards.lock().unwrap().iter().map(|card| view(card, game)).collect()
    }

    /// Сюда страница складывает файл, пока он загружается.
    pub fn draft(&self) -> PathBuf {
        self.folder.join(format!("{}.part", new_id()))
    }

    /// Делает карту из загруженного файла. `spot` нужен только картинке. Возвращает номер карты.
    pub fn add(&self, draft: &Path, name: &str, spot: Option<Spot>) -> Result<String> {
        let id = new_id();
        let folder = self.folder.join(&id);
        let added = fs::create_dir(&folder).map_err(NotAMap::from).and_then(|()| build(&folder, draft, name, spot, &id));
        let _ = fs::remove_file(draft);
        match added {
            Ok(card) => {
                journal::info(Part::Maps, "map_added", "Карта добавлена", &[("kind", &card.kind.extension()), ("bytes", &card.bytes)]);
                self.cards.lock().unwrap().insert(0, card);
                self.changes.send_replace(());
                Ok(id)
            }
            Err(error) => {
                let _ = fs::remove_dir_all(&folder);
                journal::warn(Part::Maps, "map_refused", "Файл не стал картой", &[("why", &error.0)]);
                Err(error)
            }
        }
    }

    pub fn delete(&self, id: &str) {
        let mut cards = self.cards.lock().unwrap();
        // Номер сверяем со списком: в путь попадает только то, что программа придумала сама.
        if let Some(index) = cards.iter().position(|card| card.id == id) {
            cards.remove(index);
            if let Err(error) = fs::remove_dir_all(self.folder.join(id)) {
                journal::warn(Part::Maps, "map_not_deleted", "Папка карты не удалилась", &[("why", &error)]);
            }
            self.changes.send_replace(());
        }
    }

    pub fn show(&self, id: &str, shown: bool) {
        self.change(id, |card| card.shown = shown);
    }

    pub fn set_opacity(&self, id: &str, opacity: f32) {
        self.change(id, |card| card.opacity = opacity.clamp(0.0, 1.0));
    }

    pub fn shift(&self, id: &str, shift: Move) {
        self.change(id, |card| if shift.is_sane() && card.drawing.can_move() { card.shift = shift });
    }

    /// Готовит карту для телефонов. Подвинутую и картинку собирает заново, остальные отдаёт как есть.
    pub fn send(&self, id: &str, game: i64) -> Result<()> {
        let Some(card) = self.card(id) else { return Ok(()) };
        if card.kind == Kind::Pmtiles {
            return Err(NotAMap::new("Телефон не умеет открывать PMTiles."));
        }
        let folder = self.folder.join(id);
        let file = if card.kind == Kind::Picture || card.shift != Move::NONE { PACKED } else { card.kind.source() };
        if file == PACKED {
            let drawing = card.drawing.moved(&card.shift);
            let read = |image: &GroundImage| Ok((image.file.clone(), fs::read(folder.join(&image.file))?));
            let pictures = drawing.images.iter().map(read).collect::<std::io::Result<HashMap<_, _>>>()?;
            write_whole(&folder.join(PACKED), &archive::pack(&kml::write(&card.name, &drawing), &pictures)?)?;
        }
        let bytes = fs::metadata(folder.join(file))?.len();
        let sent = Sent { game, id: new_id(), file: file.into(), bytes, shift: card.shift };
        journal::info(Part::Maps, "map_sent", "Карта доступна отряду", &[("bytes", &bytes)]);
        self.change(id, |card| card.sent = Some(sent));
        Ok(())
    }

    pub fn stop_sending(&self, id: &str) {
        self.change(id, |card| card.sent = None);
    }

    pub fn sent_files(&self, game: i64) -> Vec<SentFile> {
        let file = |card: &Card| {
            let sent = card.sent_to(Some(game))?;
            let extension = if sent.file == PACKED { "kmz" } else { card.kind.extension() };
            Some(SentFile { id: sent.id.clone(), name: format!("{}.{extension}", card.name), bytes: sent.bytes })
        };
        self.cards.lock().unwrap().iter().filter_map(file).collect()
    }

    pub fn sent_file(&self, id: &str, game: i64) -> Option<PathBuf> {
        let cards = self.cards.lock().unwrap();
        let (card, sent) = cards.iter().find_map(|card| Some((card, card.sent_to(Some(game)).filter(|sent| sent.id == id)?)))?;
        Some(self.folder.join(&card.id).join(&sent.file))
    }

    pub fn drawing(&self, id: &str) -> Option<Drawing> {
        self.card(id).map(|card| card.drawing)
    }

    pub fn thumbnail(&self, id: &str) -> Option<PathBuf> {
        self.card(id).map(|card| self.folder.join(card.id).join(THUMBNAIL)).filter(|path| path.exists())
    }

    pub fn image(&self, id: &str, number: usize) -> Option<PathBuf> {
        let card = self.card(id)?;
        Some(self.folder.join(&card.id).join(&card.drawing.images.get(number)?.file))
    }

    pub fn tile(&self, id: &str, zoom: u8, x: u32, y: u32) -> Option<Vec<u8>> {
        let (kind, path) = {
            let cards = self.cards.lock().unwrap();
            let card = cards.iter().find(|card| card.id == id)?;
            (card.kind, self.folder.join(&card.id).join(card.kind.source()))
        };
        match kind {
            Kind::Mbtiles => mbtiles::tile(&path, zoom, x, y),
            Kind::Pmtiles => pmtiles::tile(&path, zoom, x, y),
            _ => None,
        }
    }

    fn card(&self, id: &str) -> Option<Card> {
        self.cards.lock().unwrap().iter().find(|card| card.id == id).cloned()
    }

    fn change(&self, id: &str, edit: impl FnOnce(&mut Card)) {
        let mut cards = self.cards.lock().unwrap();
        let Some(card) = cards.iter_mut().find(|card| card.id == id) else { return };
        edit(card);
        if let Err(error) = save(&self.folder.join(id), card) {
            journal::error(Part::Maps, "map_not_saved", "Изменение карты не записалось", &[("why", &error)]);
        }
        self.changes.send_replace(());
    }
}

impl Card {
    fn sent_to(&self, game: Option<i64>) -> Option<&Sent> {
        self.sent.as_ref().filter(|sent| Some(sent.game) == game)
    }
}

fn view(card: &Card, game: Option<i64>) -> MapView {
    let sent = card.sent_to(game);
    MapView {
        id: card.id.clone(),
        name: card.name.clone(),
        added_at: card.added_at,
        bytes: card.bytes,
        points: card.drawing.count_points(),
        shown: card.shown,
        opacity: card.opacity,
        shift: card.shift,
        can_move: card.drawing.can_move(),
        can_send: card.kind != Kind::Pmtiles,
        sent: sent.is_some(),
        sent_outdated: sent.is_some_and(|sent| sent.shift != card.shift),
        bounds: card.drawing.bounds(),
        tiles: card.drawing.tiles.clone(),
    }
}

fn build(folder: &Path, draft: &Path, name: &str, spot: Option<Spot>, id: &str) -> Result<Card> {
    let kind = Kind::of(draft)?;
    let source = folder.join(kind.source());
    fs::rename(draft, &source)?;
    let mut name = title_of(name);
    let drawing = match kind {
        Kind::Kmz => {
            let mut archive = Archive::open(&source)?;
            let kml = kml::read(&archive.main_kml()?)?;
            name = kml.name.map(|title| title_of(&title)).filter(|_| name.is_empty()).unwrap_or(name);
            unpack(folder, kml.drawing, |href| archive.picture(href))?
        }
        // Картинки лежат отдельно от KML, а сюда пришёл только он.
        Kind::Kml => unpack(folder, kml::read(&fs::read_to_string(&source)?)?.drawing, |_| Ok(None))?,
        Kind::Picture => {
            if fs::metadata(&source)?.len() > MAX_PICTURE {
                return Err(NotAMap::new("Картинка больше 200 МБ."));
            }
            let picture = picture::read(fs::read(&source)?)?;
            let spot = spot.ok_or_else(|| NotAMap::new("Непонятно, куда положить картинку."))?;
            let corners = lay(&spot, f64::from(picture.height) / f64::from(picture.width));
            Drawing { images: vec![GroundImage { file: keep(folder, 0, picture)?, corners }], ..Drawing::default() }
        }
        Kind::Mbtiles => {
            let (tiles, title) = mbtiles::describe(&source)?;
            name = title.map(|title| title_of(&title)).filter(|_| name.is_empty()).unwrap_or(name);
            Drawing { tiles: Some(tiles), ..Drawing::default() }
        }
        Kind::Pmtiles => Drawing { tiles: Some(pmtiles::describe(&source)?), ..Drawing::default() },
    };
    if drawing.is_empty() {
        return Err(NotAMap::new("В файле нечего показать на карте."));
    }
    if name.is_empty() {
        name = "Карта".into();
    }
    let bytes = fs::metadata(&source)?.len();
    let card =
        Card { id: id.into(), name, kind, added_at: unix_ms(), bytes, shown: true, opacity: 1.0, shift: Move::NONE, sent: None, drawing };
    save(folder, &card)?;
    Ok(card)
}

/// Достаёт картинки и называет их по-своему: имена из чужого файла в пути не попадают.
fn unpack(folder: &Path, mut drawing: Drawing, mut read: impl FnMut(&str) -> Result<Option<Vec<u8>>>) -> Result<Drawing> {
    let mut images = Vec::new();
    for image in drawing.images {
        let Some(bytes) = read(&image.file)? else { continue };
        let file = keep(folder, images.len(), picture::read(bytes)?)?;
        images.push(GroundImage { file, corners: image.corners });
    }
    drawing.images = images;
    Ok(drawing)
}

fn keep(folder: &Path, number: usize, picture: picture::Picture) -> Result<String> {
    let file = format!("image-{number}.{}", picture.extension);
    fs::write(folder.join(&file), picture.shown)?;
    if number == 0 {
        fs::write(folder.join(THUMBNAIL), picture.thumbnail)?;
    }
    Ok(file)
}

/// Кладёт картинку ровно, серединой в указанное место.
fn lay(spot: &Spot, height_to_width: f64) -> [Place; 4] {
    let squeeze = spot.lat.to_radians().cos();
    let half_lon = spot.span.clamp(1e-7, 0.5) * 180.0;
    let half_lat = half_lon * height_to_width * squeeze;
    let area = Area { south: spot.lat - half_lat, west: spot.lon - half_lon, north: spot.lat + half_lat, east: spot.lon + half_lon };
    kml::turned_corners(&area, 0.0)
}

fn save(folder: &Path, card: &Card) -> std::io::Result<()> {
    write_whole(&folder.join(CARD), &serde_json::to_vec(card)?)
}

/// Имя файла без пути и расширения, только для показа.
fn title_of(name: &str) -> String {
    let name = name.rsplit(['/', '\\']).next().unwrap_or_default();
    let title = name.rsplit_once('.').map_or(name, |(title, _)| title);
    title.chars().filter(|sign| !sign.is_control()).take(MAX_NAME).collect::<String>().trim().to_owned()
}

fn new_id() -> String {
    random_bytes::<8>().iter().map(|byte| format!("{byte:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use super::*;

    struct Folder(PathBuf);

    impl Folder {
        fn new(name: &str) -> Self {
            let path = std::env::temp_dir().join(format!("meshmap-maps-{name}-{}", std::process::id()));
            let _ = fs::remove_dir_all(&path);
            Self(path)
        }
    }

    impl Drop for Folder {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    fn png(width: u32, height: u32) -> Vec<u8> {
        let mut out = std::io::Cursor::new(Vec::new());
        image::DynamicImage::new_rgb8(width, height).write_to(&mut out, image::ImageFormat::Png).unwrap();
        out.into_inner()
    }

    fn kmz(files: &[(&str, &[u8])]) -> Vec<u8> {
        let mut zip = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
        for (name, bytes) in files {
            zip.start_file(*name, zip::write::SimpleFileOptions::default()).unwrap();
            zip.write_all(bytes).unwrap();
        }
        zip.finish().unwrap().into_inner()
    }

    fn add(maps: &Maps, name: &str, bytes: &[u8]) -> Result<String> {
        let draft = maps.draft();
        fs::write(&draft, bytes).unwrap();
        maps.add(&draft, name, Some(Spot { lon: 28.7, lat: 60.7, span: 1e-4 }))
    }

    #[test]
    fn archive_cannot_write_outside_its_folder() {
        let folder = Folder::new("escape");
        let maps = Maps::open(folder.0.join("maps")).unwrap();
        let kml = r#"<kml><Document><GroundOverlay><Icon><href>../../evil.png</href></Icon><LatLonBox><north>60.8</north><south>60.7</south><east>28.9</east><west>28.7</west></LatLonBox></GroundOverlay></Document></kml>"#;
        let id = add(&maps, "../../Полигон.kmz", &kmz(&[("doc.kml", kml.as_bytes()), ("../../evil.png", &png(4, 4))])).unwrap();
        assert_eq!(maps.list(None)[0].name, "Полигон");
        assert_eq!(maps.image(&id, 0).unwrap(), folder.0.join("maps").join(&id).join("image-0.png"));
        assert!(!folder.0.join("evil.png").exists() && !folder.0.join("../evil.png").exists());
    }

    #[test]
    fn picture_becomes_a_map_the_phone_can_read() {
        let folder = Folder::new("picture");
        let maps = Maps::open(folder.0.clone()).unwrap();
        let id = add(&maps, "план.png", &png(40, 20)).unwrap();
        maps.shift(&id, Move { turn: 90.0, ..Move::NONE });
        maps.send(&id, 1).unwrap();

        let sent = maps.sent_files(1);
        assert_eq!(sent[0].name, "план.kmz");
        let mut archive = Archive::open(&maps.sent_file(&sent[0].id, 1).unwrap()).unwrap();
        let drawing = kml::read(&archive.main_kml().unwrap()).unwrap().drawing;
        assert!(archive.picture(&drawing.images[0].file).unwrap().is_some());
        // Повёрнутая на четверть картинка 2:1 стала выше, чем шире.
        let area = drawing.bounds().unwrap();
        assert!((area.north - area.south) > (area.east - area.west) * area.north.to_radians().cos());

        // Следующему отряду чужая карта не достаётся.
        assert!(maps.sent_files(2).is_empty() && maps.sent_file(&sent[0].id, 2).is_none());

        // Список переживает перезапуск, а удалённая карта исчезает вместе с папкой.
        assert_eq!(Maps::open(folder.0.clone()).unwrap().list(Some(1)), maps.list(Some(1)));
        maps.delete(&id);
        assert!(!folder.0.join(&id).exists() && maps.sent_files(1).is_empty());
    }

    #[test]
    fn rubbish_is_refused_and_leaves_nothing() {
        let folder = Folder::new("rubbish");
        let maps = Maps::open(folder.0.clone()).unwrap();
        for bytes in [&b"hello"[..], b"", b"PK\x03\x04broken", b"<kml></kml>", &kmz(&[("readme.txt", b"hi")])] {
            assert!(add(&maps, "a.kmz", bytes).is_err());
        }
        assert_eq!(fs::read_dir(&folder.0).unwrap().count(), 0);
    }
}
