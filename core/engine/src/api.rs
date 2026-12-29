use meshmap_proto::{MarkerKind, Pace, Paint};
use meshmap_share::Placement;
use serde::{Deserialize, Serialize};

/// Текущее время с двух часов.
#[derive(Debug, Clone, Copy)]
pub struct Now {
    /// Дата и время телефона, миллисекунды Unix. Пользователь может их перевести.
    pub unix_ms: u64,
    /// Часы, которые только идут вперёд. По ним считаются все паузы.
    pub steady_ms: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Fix {
    pub lat: f64,
    pub lon: f64,
    /// Куда человек идёт. `None`: пока никуда не шёл.
    pub course: Option<f64>,
    pub speed: f64,
    pub accuracy: f64,
    /// Время по спутникам, миллисекунды Unix.
    pub gps_time_ms: Option<u64>,
}

/// Как карту передвинули относительно её файла: масштаб, поворот по часовой в градусах, потом сдвиг.
/// Всё в плоскости Меркатора от её начала.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct MapPlace {
    pub scale: f64,
    pub turn: f64,
    pub dx: f64,
    pub dy: f64,
}

impl From<Placement> for MapPlace {
    fn from(Placement { scale, turn, dx, dy }: Placement) -> Self {
        Self { scale, turn, dx, dy }
    }
}

impl From<MapPlace> for Placement {
    fn from(MapPlace { scale, turn, dx, dy }: MapPlace) -> Self {
        Self { scale, turn, dx, dy }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Event {
    /// Раз в секунду, пока приложение работает.
    Tick,

    // Связь
    PeerSeen {
        peer: u32,
        /// Сила его рекламы, дБм. `None`: телефон её не измерил.
        rssi: Option<i8>,
    },
    ConnectFailed { peer: u32 },
    LinkUp {
        link: u32,
        outgoing: bool,
        mtu: usize,
        /// Соединение телефона с сервером, а не Bluetooth.
        #[serde(default)]
        server: bool,
    },
    LinkDown { link: u32 },
    LinkRssi { link: u32, rssi: i8 },
    Packet { link: u32, data: String },

    // GPS
    Fix(Fix),

    // Игрок и отряд
    SetCallsign { callsign: String },
    SetColor { color: PaintType },
    /// Изменить кнопку состояния. `id` нет: добавить новую.
    PutButton { id: Option<u16>, title: String, sign: u8, paint: PaintType },
    /// Убрать кнопку. Если я сейчас в этом состоянии, стану «Жив».
    RemoveButton { id: u16 },
    /// Вернуть «Жив», «Ранен» или «Мёртв».
    RestoreButton { id: u16 },
    CreateSquad { name: String, duration_secs: u32 },
    JoinSquad { code: String },
    /// Карта без отряда и без радио.
    OpenSolo,
    ResumeGame { game: i64 },
    DeleteGame { game: i64 },
    LeaveGame,

    // В игре
    /// Номер кнопки, которую нажали.
    SetVitals { vitals: u16 },
    PlaceMarker { lat: f64, lon: f64, kind: MarkerType, lifetime_secs: u32 },
    /// Метка со своим рисунком. `image` это готовый маленький файл в Base64.
    PlaceOwnMarker { lat: f64, lon: f64, title: String, image: String, lifetime_secs: u32 },
    RemoveMarker { slot: u16 },
    ProlongMarker { author: u32, slot: u16, by_secs: u32 },
    WatchTrail { player: u32, on: bool },
    /// Следы сразу всех остальных.
    WatchTrails { on: bool },
    WatchMyTrail { on: bool },
    /// Капитан меняет код отряда. `remove`: кого при этом исключить.
    ChangeCode { remove: Option<u32> },

    // Сервер отряда
    /// Подключиться к серверу из кода или ссылки и рассказать о нём отряду.
    ConnectServer { code: String },
    /// Раздавать сервер отряду. Перестать может тот, кто раздал, или капитан.
    ShareServer { on: bool },
    /// Отключить сервер только на этом телефоне.
    DisconnectServer,
    /// Сам сервер называет свои имя, ключ и адреса.
    AnnounceServer { code: String },

    // Частота обмена
    /// Задать её всему отряду. Могут капитан и сервер.
    SetPace { pace: PaceType },

    // Карта отряду
    /// Предложить отряду файл карты. Качают его только те, кто согласится.
    ShareMap { path: String, name: String, place: Option<MapPlace>, opacity: f64 },
    /// Качать предложенную карту в файл `into`.
    AcceptMap { map: String, into: String },
    /// Отклонить или забыть предложение. Повторно оно не всплывёт.
    DeclineMap { map: String },

    // Мои треки
    RecordTrack { on: bool },
    DeleteTrack { track: i64 },
}

/// Вопросы о том, чего нет в снимке, потому что оно большое или нужно редко.
#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Query {
    Track { track: i64 },
    /// Рисунок метки в Base64.
    Picture { picture: String },
    /// Что записано в коде или ссылке. Ничего не меняет.
    ReadCode { code: String },
    Links,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Action {
    /// Показывать себя соседям и искать их по этому идентификатору.
    StartRadio { service: String, me: u32 },
    StopRadio,
    Connect { peer: u32 },
    Disconnect { link: u32 },
    Send { link: u32, data: String },
}

/// Почему просьба игрока не выполнена.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Refusal {
    NotAnInvite,
    NewerVersion,
    GameEnded,
    /// Рисунок метки слишком большой для сети.
    PictureTooBig,
    /// В коде нет сервера.
    NotAServer,
    /// У этого сервера другой отряд.
    OtherSquad,
    /// Карта слишком большая, чтобы отдавать её по Bluetooth.
    MapTooBig,
    /// Файл карты не читается.
    MapUnreadable,
}

#[derive(Debug, Default, Clone, PartialEq, Eq, Serialize)]
pub struct Outcome {
    pub actions: Vec<Action>,
    /// Снимок состояния изменился, экран пора обновить.
    pub changed: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub refusal: Option<Refusal>,
}

macro_rules! mirror {
    ($(#[$meta:meta])* $name:ident <=> $inner:ty { $($variant:ident),+ $(,)? }) => {
        $(#[$meta])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
        #[serde(rename_all = "camelCase")]
        pub enum $name { $($variant),+ }

        impl From<$inner> for $name {
            fn from(value: $inner) -> Self {
                match value { $(<$inner>::$variant => Self::$variant),+ }
            }
        }

        impl From<$name> for $inner {
            fn from(value: $name) -> Self {
                match value { $($name::$variant => Self::$variant),+ }
            }
        }
    };
}

/// Цвет на границе с экраном.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "camelCase")]
pub enum PaintType {
    /// Номер в палитре приложения.
    Ready { number: u8 },
    /// Свой цвет: `0xRRGGBB`.
    Own { rgb: u32 },
}

impl From<Paint> for PaintType {
    fn from(paint: Paint) -> Self {
        match paint {
            Paint::Ready(number) => Self::Ready { number },
            Paint::Own([red, green, blue]) => Self::Own { rgb: u32::from_be_bytes([0, red, green, blue]) },
        }
    }
}

impl From<PaintType> for Paint {
    fn from(paint: PaintType) -> Self {
        match paint {
            PaintType::Ready { number } => Self::Ready(number % Self::READY),
            PaintType::Own { rgb } => {
                let [_, red, green, blue] = rgb.to_be_bytes();
                Self::Own([red, green, blue])
            }
        }
    }
}

/// Частота обмена на границе с экраном. Что значат числа, описано у [`Pace`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PaceType {
    pub every_secs: u16,
    pub drift_m: u16,
    pub pause_secs: u16,
}

impl From<Pace> for PaceType {
    fn from(Pace { every_secs, drift_m, pause_secs }: Pace) -> Self {
        Self { every_secs, drift_m, pause_secs }
    }
}

impl From<PaceType> for Pace {
    fn from(PaceType { every_secs, drift_m, pause_secs }: PaceType) -> Self {
        Self { every_secs, drift_m, pause_secs }
    }
}

mirror!(
    /// Имена меток на границе с Kotlin. Отдельно от чисел в протоколе.
    MarkerType <=> MarkerKind { Infantry, Vehicle, Mortar, Sniper, Danger, Rally, Medic, Ammo }
);
