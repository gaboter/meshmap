use crate::{DecodeError, PlayerId, Reader, Stamp, Writer};

const EARTH_RADIUS_M: f64 = 6_371_008.8;

/// Место на карте в градусах.
///
/// По сети идут полные координаты, а не смещение от центра полигона: отряд обычно
/// собирают дома, и центр, взятый в этот момент, оказался бы за десятки километров.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GeoPoint {
    pub lat: f64,
    pub lon: f64,
}

impl GeoPoint {
    const SCALE: f64 = 1e7;
    /// На столько шагов три байта делят весь диапазон координаты.
    const SHORT_STEPS: f64 = (1 << 24) as f64;

    pub fn is_valid(&self) -> bool {
        self.lat.abs() <= 90.0 && self.lon.abs() <= 180.0
    }

    pub fn distance_m(&self, other: &GeoPoint) -> f64 {
        let (lat1, lat2) = (self.lat.to_radians(), other.lat.to_radians());
        let half_lat = (lat2 - lat1) / 2.0;
        let half_lon = (other.lon - self.lon).to_radians() / 2.0;
        let a = half_lat.sin().powi(2) + lat1.cos() * lat2.cos() * half_lon.sin().powi(2);
        2.0 * EARTH_RADIUS_M * a.sqrt().min(1.0).asin()
    }

    /// Точка в `meters` отсюда по направлению `heading` (градусы от севера по часовой).
    pub fn shifted(&self, heading: f64, meters: f64) -> GeoPoint {
        let heading = heading.to_radians();
        let north = meters * heading.cos() / EARTH_RADIUS_M;
        let east = meters * heading.sin() / (EARTH_RADIUS_M * self.lat.to_radians().cos());
        GeoPoint { lat: self.lat + north.to_degrees(), lon: self.lon + east.to_degrees() }
    }

    fn encode(&self, out: &mut Writer) {
        out.i32((self.lat * Self::SCALE).round() as i32).i32((self.lon * Self::SCALE).round() as i32);
    }

    /// По три байта на координату. Округление сдвигает точку не больше чем на 1,4 м у экватора
    /// и на 0,9 м на широте Москвы, это меньше ошибки GPS.
    fn encode_short(&self, out: &mut Writer) {
        let lat = ((self.lat + 90.0) / 180.0 * Self::SHORT_STEPS).round().clamp(0.0, Self::SHORT_STEPS - 1.0);
        // Долгота замкнута в круг: 180° и −180° это одно и то же место.
        let lon = ((self.lon + 180.0) / 360.0 * Self::SHORT_STEPS).round().rem_euclid(Self::SHORT_STEPS);
        out.u24(lat as u32).u24(lon as u32);
    }

    fn decode_short(input: &mut Reader) -> Result<Self, DecodeError> {
        let lat = f64::from(input.u24()?) / Self::SHORT_STEPS * 180.0 - 90.0;
        let lon = f64::from(input.u24()?) / Self::SHORT_STEPS * 360.0 - 180.0;
        Ok(Self { lat, lon })
    }

    fn decode(input: &mut Reader) -> Result<Self, DecodeError> {
        let lat = f64::from(input.i32()?) / Self::SCALE;
        let lon = f64::from(input.i32()?) / Self::SCALE;
        let point = Self { lat, lon };
        point.is_valid().then_some(point).ok_or(DecodeError::OutOfRange)
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Position {
    pub point: GeoPoint,
    /// Куда человек идёт, градусы от севера по часовой, с шагом 1,4°. `None`: ещё никуда не шёл.
    pub heading: Option<f64>,
    /// Метры в секунду, с шагом 0,25.
    pub speed: f64,
    /// Радиус, в который место попадает с вероятностью 68%, метры.
    pub accuracy: f64,
}

impl Position {
    /// Длина всегда одна, поэтому по сети она не передаётся.
    pub const LEN: usize = 9;

    /// Последнее значение байта занято под «неизвестно».
    const HEADINGS: u8 = 255;
    const HEADING_STEP: f64 = 360.0 / Self::HEADINGS as f64;
    const SPEED_STEP: f64 = 0.25;

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        self.point.encode_short(&mut out);
        let heading = self.heading.map_or(Self::HEADINGS, |degrees| {
            ((degrees.rem_euclid(360.0) / Self::HEADING_STEP).round() as u32 % u32::from(Self::HEADINGS)) as u8
        });
        out.u8(heading)
            .u8((self.speed / Self::SPEED_STEP).round().clamp(0.0, 255.0) as u8)
            .u8(self.accuracy.round().clamp(0.0, 255.0) as u8);
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        // Позиции прежнего формата остались в сохранённых играх, они длиннее.
        if bytes.len() != Self::LEN {
            return Err(DecodeError::WrongLength);
        }
        let mut input = Reader::new(bytes);
        Ok(Self {
            point: GeoPoint::decode_short(&mut input)?,
            heading: Some(input.u8()?).filter(|step| *step < Self::HEADINGS).map(|step| f64::from(step) * Self::HEADING_STEP),
            speed: f64::from(input.u8()?) * Self::SPEED_STEP,
            accuracy: f64::from(input.u8()?),
        })
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum Vitals {
    Alive = 0,
    Wounded = 1,
    Dead = 2,
}

impl TryFrom<u8> for Vitals {
    type Error = DecodeError;

    fn try_from(value: u8) -> Result<Self, DecodeError> {
        match value {
            0 => Ok(Self::Alive),
            1 => Ok(Self::Wounded),
            2 => Ok(Self::Dead),
            other => Err(DecodeError::UnknownValue(other)),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Status {
    pub vitals: Vitals,
    pub since: Stamp,
}

impl Status {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u8(self.vitals as u8).u24(self.since.secs());
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(Self { vitals: Vitals::try_from(input.u8()?)?, since: Stamp::from_secs(input.u24()?) })
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Profile {
    pub public_key: [u8; 32],
    pub joined: Stamp,
    pub left: bool,
    /// Это не человек, а компьютер отряда: места у него нет и капитаном он не бывает.
    pub server: bool,
    pub callsign: String,
    /// Номер цвета в палитре приложения. `None`: запись сделала прежняя версия, она о цветах не знает.
    pub color: Option<u8>,
}

impl Profile {
    /// Технический потолок формата. В интерфейсе длинный позывной просто обрезан многоточием.
    pub const MAX_CALLSIGN_BYTES: usize = 255;
    const LEFT: u8 = 1;
    const SERVER: u8 = 2;

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.raw(&self.public_key).u24(self.joined.secs()).u8(self.flags()).block(self.callsign.as_bytes());
        // Цвет стоит последним: прежняя версия читает запись до позывного и лишнего не замечает.
        if let Some(color) = self.color {
            out.u8(color);
        }
        out.finish()
    }

    fn flags(&self) -> u8 {
        (if self.left { Self::LEFT } else { 0 }) | (if self.server { Self::SERVER } else { 0 })
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let public_key = input.array()?;
        let joined = Stamp::from_secs(input.u24()?);
        let flags = input.u8()?;
        let callsign = std::str::from_utf8(input.block()?).map_err(|_| DecodeError::BadText)?;
        if callsign.len() > Self::MAX_CALLSIGN_BYTES {
            return Err(DecodeError::OutOfRange);
        }
        Ok(Self {
            public_key,
            joined,
            left: flags & Self::LEFT != 0,
            server: flags & Self::SERVER != 0,
            callsign: callsign.to_owned(),
            color: if input.is_empty() { None } else { Some(input.u8()?) },
        })
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum MarkerKind {
    Infantry = 0,
    Vehicle = 1,
    Mortar = 2,
    Sniper = 3,
    Danger = 4,
    Rally = 5,
    Medic = 6,
    Ammo = 7,
}

impl TryFrom<u8> for MarkerKind {
    type Error = DecodeError;

    fn try_from(value: u8) -> Result<Self, DecodeError> {
        const ALL: [MarkerKind; 8] = [
            MarkerKind::Infantry,
            MarkerKind::Vehicle,
            MarkerKind::Mortar,
            MarkerKind::Sniper,
            MarkerKind::Danger,
            MarkerKind::Rally,
            MarkerKind::Medic,
            MarkerKind::Ammo,
        ];
        ALL.get(usize::from(value)).copied().ok_or(DecodeError::UnknownValue(value))
    }
}

/// Отпечаток рисунка. Одинаковые рисунки у всех игроков называются одинаково.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct PictureId(pub [u8; 8]);

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MarkerSign {
    Common(MarkerKind),
    /// Рисунок идёт отдельной ячейкой и может прийти позже метки.
    Own { picture: PictureId, title: String },
}

impl MarkerSign {
    const OWN: u8 = 0xFF;
}

#[derive(Debug, Clone, PartialEq)]
pub struct Marker {
    pub point: GeoPoint,
    pub sign: MarkerSign,
    pub created: Stamp,
    pub expires: Stamp,
    pub removed: bool,
}

impl Marker {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        self.point.encode(&mut out);
        out.u8(match &self.sign {
            MarkerSign::Common(kind) => *kind as u8,
            MarkerSign::Own { .. } => MarkerSign::OWN,
        });
        out.u24(self.created.secs()).u24(self.expires.secs()).u8(u8::from(self.removed));
        if let MarkerSign::Own { picture, title } = &self.sign {
            out.raw(&picture.0).block(title.as_bytes());
        }
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let point = GeoPoint::decode(&mut input)?;
        let sign = input.u8()?;
        let (created, expires) = (Stamp::from_secs(input.u24()?), Stamp::from_secs(input.u24()?));
        let removed = input.u8()? != 0;
        let sign = if sign == MarkerSign::OWN {
            let picture = PictureId(input.array()?);
            let title = std::str::from_utf8(input.block()?).map_err(|_| DecodeError::BadText)?;
            MarkerSign::Own { picture, title: title.to_owned() }
        } else {
            MarkerSign::Common(MarkerKind::try_from(sign)?)
        };
        Ok(Self { point, sign, created, expires, removed })
    }
}

/// «Метка такая-то жива до такого-то времени». Продлить чужую метку может любой.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Extension {
    pub owner: PlayerId,
    pub slot: u16,
    pub until: Stamp,
}

impl Extension {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u32(self.owner.0).u16(self.slot).u24(self.until.secs());
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(Self {
            owner: PlayerId(input.u32()?),
            slot: input.u16()?,
            until: Stamp::from_secs(input.u24()?),
        })
    }
}

/// Автор записи первым соединился с новичком. Время входа это время самой записи.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Vouch {
    pub newcomer: PlayerId,
}

impl Vouch {
    pub fn encode(&self) -> Vec<u8> {
        self.newcomer.0.to_be_bytes().to_vec()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        Ok(Self { newcomer: PlayerId(Reader::new(bytes).u32()?) })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const HOME: GeoPoint = GeoPoint { lat: 60.0, lon: 30.0 };

    #[test]
    fn position_fits_nine_bytes() {
        let position = Position { point: HOME, heading: Some(359.9), speed: 1.4, accuracy: 6.0 };
        let bytes = position.encode();
        assert_eq!(bytes.len(), Position::LEN);
        let decoded = Position::decode(&bytes).unwrap();
        assert_eq!(decoded.heading, Some(0.0));
        let standing = Position { heading: None, ..position };
        assert_eq!(Position::decode(&standing.encode()).unwrap().heading, None);
        assert_eq!(decoded.speed, 1.5);
        assert_eq!(decoded.accuracy, 6.0);
    }

    #[test]
    fn short_coordinates_keep_the_place_everywhere() {
        let mut worst: f64 = 0.0;
        for lat in -900..=900 {
            for lon in (-1800..=1800).step_by(7) {
                // Дробная добавка уводит точки с ровной сетки, на которой ошибка случайно мала.
                let point = GeoPoint {
                    lat: (f64::from(lat) / 10.0 + 0.012_345_6).min(90.0),
                    lon: (f64::from(lon) / 10.0 + 0.065_432_1).min(180.0),
                };
                let mut out = Writer::new();
                point.encode_short(&mut out);
                let decoded = GeoPoint::decode_short(&mut Reader::new(&out.finish())).unwrap();
                assert!(decoded.is_valid());
                worst = worst.max(decoded.distance_m(&point));
            }
        }
        assert!(worst < 1.4, "сдвиг {worst} м");
    }

    #[test]
    fn old_long_position_is_rejected() {
        assert_eq!(Position::decode(&[0; 11]), Err(DecodeError::WrongLength));
    }

    #[test]
    fn shift_and_distance_agree() {
        for heading in [0.0, 90.0, 200.0] {
            let moved = HOME.shifted(heading, 500.0);
            assert!((HOME.distance_m(&moved) - 500.0).abs() < 1.0);
        }
    }

    #[test]
    fn profile_reads_the_old_record_without_color() {
        let profile = Profile {
            public_key: [7; 32],
            joined: Stamp::from_secs(5),
            left: false,
            server: false,
            callsign: "Лис".into(),
            color: Some(11),
        };
        let bytes = profile.encode();
        assert_eq!(Profile::decode(&bytes).as_ref(), Ok(&profile));
        let old = Profile { color: None, ..profile };
        assert_eq!(old.encode(), bytes[..bytes.len() - 1], "цвет занимает один байт в конце");
        assert_eq!(Profile::decode(&old.encode()), Ok(old));
    }

    #[test]
    fn own_marker_survives_encoding() {
        let marker = Marker {
            point: HOME,
            sign: MarkerSign::Own { picture: PictureId([7; 8]), title: "Склад".into() },
            created: Stamp::from_secs(5),
            expires: Stamp::from_secs(900),
            removed: false,
        };
        assert_eq!(Marker::decode(&marker.encode()), Ok(marker));
    }

    #[test]
    fn impossible_coordinates_are_rejected() {
        let mut out = Writer::new();
        out.i32(i32::MAX).i32(0);
        assert_eq!(GeoPoint::decode(&mut Reader::new(&out.finish())), Err(DecodeError::OutOfRange));
    }
}
