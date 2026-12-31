use meshmap_proto::{Look, VitalsId};
use serde::{Deserialize, Serialize};

use crate::api::{MapPlace, MarkerType, PaceType, PaintType};

/// Всё, что нужно экрану. Время везде в миллисекундах Unix, возраст считает интерфейс.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Snapshot {
    pub callsign: Option<String>,
    /// Мои кнопки состояния по порядку.
    pub buttons: Vec<VitalsSnapshot>,
    /// Убранные «Жив», «Ранен» и «Мёртв»: их можно вернуть.
    pub removed_buttons: Vec<VitalsSnapshot>,
    pub game: Option<GameSnapshot>,
    /// Прошлые игры, новые сверху.
    pub games: Vec<GameCard>,
    pub recording: RecordingSnapshot,
    /// Готовые треки, новые сверху. Того, что пишется сейчас, здесь нет.
    pub tracks: Vec<TrackCard>,
}

/// Состояние вместе с его видом.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VitalsSnapshot {
    /// 0 жив, 1 ранен, 2 мёртв, дальше у каждого игрока свои.
    pub id: u16,
    pub title: String,
    /// Номер значка в приложении.
    pub sign: u8,
    pub paint: PaintType,
}

impl VitalsSnapshot {
    pub(crate) fn new(id: VitalsId, look: Look) -> Self {
        Self { id: id.0, title: look.title, sign: look.sign, paint: look.paint.into() }
    }

    pub(crate) fn look(&self) -> Look {
        Look { title: self.title.clone(), sign: self.sign, paint: self.paint.into() }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RecordingSnapshot {
    pub on: bool,
    /// Записать не вышло: на телефоне нет места.
    pub failed: bool,
    pub started_at: Option<u64>,
    pub meters: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackCard {
    pub id: i64,
    pub game: Option<i64>,
    pub started_at: u64,
    pub ended_at: u64,
    pub meters: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
pub enum Answer {
    Track(TrackSnapshot),
    Picture(Option<String>),
    Links(LinksSnapshot),
    /// `None`: это не код отряда и не ссылка на сервер.
    Code(Option<CodeSnapshot>),
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CodeSnapshot {
    /// Название отряда. `None`: компьютер ещё без отряда, его передаст телефон.
    pub squad: Option<String>,
    /// Это тот отряд, который сейчас открыт.
    pub this_squad: bool,
    pub ended: bool,
    pub server: Option<ServerCardSnapshot>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerCardSnapshot {
    /// Не меняется, даже если у сервера сменился адрес.
    pub id: String,
    pub name: String,
    pub addresses: Vec<String>,
    /// Ключ AES-256 в Base64: им закрывают код отряда, который телефон передаёт компьютеру.
    pub key: String,
}

/// Сервер, к которому этот телефон должен быть подключён.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerSnapshot {
    pub card: ServerCardSnapshot,
    /// Ключ AES-256 в Base64 для карт и журналов. Меняется вместе с кодом отряда.
    pub files_key: String,
    /// Отряд о сервере знает.
    pub shared: bool,
    /// Кто рассказал о нём последним.
    pub shared_by: Option<u32>,
    /// Сколько записей ждёт, пока связь с сервером вернётся.
    pub waiting: usize,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackSnapshot {
    /// Все состояния, какие могут встретиться в точках.
    pub looks: Vec<VitalsSnapshot>,
    pub points: Vec<TrackPointSnapshot>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackPointSnapshot {
    pub at: u64,
    pub place: Place,
    pub vitals: u16,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LinksSnapshot {
    pub links: Vec<LinkSnapshot>,
    /// Сколько записей об игре хранит этот телефон.
    pub records: usize,
    /// Который это код отряда по счёту.
    pub epoch: u16,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LinkSnapshot {
    pub peer: Option<u32>,
    pub callsign: Option<String>,
    pub outgoing: bool,
    /// Соединение с сервером, а не Bluetooth.
    pub server: bool,
    /// Код отряда у соседа такой же.
    pub in_step: bool,
    pub rssi: Option<i8>,
    pub age_ms: u64,
    pub sent_bytes: u64,
    pub received_bytes: u64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GameCard {
    pub id: i64,
    pub name: String,
    pub opened_at: u64,
    pub ends_at: u64,
    /// Код ещё действует.
    pub can_resume: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GameSnapshot {
    pub id: i64,
    pub name: String,
    /// Карта без отряда.
    pub solo: bool,
    /// То, что показывает QR.
    pub code: String,
    /// То же ссылкой, если у отряда есть сервер.
    pub link: Option<String>,
    pub server: Option<ServerSnapshot>,
    pub me: u32,
    pub captain: Option<u32>,
    pub pace: PaceSnapshot,
    /// Код отряда сменился, а мне новый не прислали.
    pub locked_out: bool,
    /// Следы включены сразу у всех остальных.
    pub trails_on: bool,
    pub my_trail_on: bool,
    pub players: Vec<PlayerSnapshot>,
    pub markers: Vec<MarkerSnapshot>,
    /// Карты, которые предлагают другие.
    pub offers: Vec<OfferSnapshot>,
}

/// Частота обмена отряда.
#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PaceSnapshot {
    pub rule: PaceType,
    /// Место старше этого устарело: новое должно было уже прийти.
    pub fresh_ms: u64,
    /// Кто и когда её задал. `None`: обычная, её никто не менял.
    pub set_by: Option<u32>,
    pub set_at: Option<u64>,
}

/// Карта, которую предлагает кто-то из отряда.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OfferSnapshot {
    /// SHA-256 файла.
    pub map: String,
    pub name: String,
    pub bytes: u64,
    pub author: u32,
    pub place: Option<MapPlace>,
    pub opacity: f64,
    pub state: OfferState,
    /// От 0 до 1.
    pub progress: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum OfferState {
    Offered,
    Loading,
    /// Файл целый, отпечаток сверен.
    Done,
    /// Автор давно недоступен или файл не записался. Согласиться можно снова.
    Failed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum LinkState {
    Good,
    Weak,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Place {
    pub lat: f64,
    pub lon: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayerSnapshot {
    pub id: u32,
    pub callsign: Option<String>,
    pub color: PaintType,
    /// Компьютер отряда, а не человек.
    pub server: bool,
    pub vitals: VitalsSnapshot,
    pub vitals_since: Option<u64>,
    pub place: Option<Place>,
    /// Куда человек идёт. `None`: ещё никуда не шёл.
    pub course: Option<f64>,
    /// Метры в секунду.
    pub speed: f64,
    /// Погрешность места, метры.
    pub accuracy: f64,
    /// Когда человек был в этом месте.
    pub place_at: Option<u64>,
    pub last_heard: u64,
    /// Есть только у тех, с кем прямое соединение.
    pub link: Option<LinkState>,
    /// Самая свежая новость о человеке, пришедшая по Bluetooth: от него самого или через других.
    pub by_bluetooth: Option<u64>,
    /// То же через сервер.
    pub by_server: Option<u64>,
    /// Игрок попросил показать след. Точек в нём может ещё не быть.
    pub trail_on: bool,
    /// Куски следа. Пусто, если след не включён.
    pub trail: Vec<TrailSnapshot>,
}

/// Кусок следа, пройденный без разрывов связи в одном состоянии.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrailSnapshot {
    pub vitals: u16,
    /// Цвет состояния. `None`: человек жив, и след его собственного цвета.
    pub paint: Option<PaintType>,
    pub points: Vec<Place>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MarkerSnapshot {
    pub author: u32,
    pub slot: u16,
    /// `None`: у метки свой рисунок.
    pub kind: Option<MarkerType>,
    /// Название своей метки.
    pub title: Option<String>,
    /// Рисунок своей метки. `None`, пока он не пришёл.
    pub picture: Option<String>,
    pub place: Place,
    pub author_callsign: Option<String>,
    pub expires_at: u64,
}
