use crate::{DecodeError, PlayerId, Reader, Stamp, Writer};

/// Номер состояния. Первые три есть у всех, остальные каждый заводит себе сам, и у разных игроков
/// одинаковый номер значит разное. Удалённый номер заново не выдаётся.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct VitalsId(pub u16);

impl VitalsId {
    pub const ALIVE: Self = Self(0);
    pub const WOUNDED: Self = Self(1);
    pub const DEAD: Self = Self(2);
    pub const STANDARD: [Self; 3] = [Self::ALIVE, Self::WOUNDED, Self::DEAD];
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Status {
    pub vitals: VitalsId,
    pub since: Stamp,
}

impl Status {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u16(self.vitals.0).u24(self.since.secs());
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(Self { vitals: VitalsId(input.u16()?), since: Stamp::from_secs(input.u24()?) })
    }
}

/// Цвет игрока или его состояния.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Paint {
    /// Номер в палитре приложения. Днём и ночью у одного номера разные оттенки.
    Ready(u8),
    /// Свой цвет, красный, зелёный и синий.
    Own([u8; 3]),
}

impl Paint {
    /// Сколько цветов в палитре.
    pub const READY: u8 = 10;
    const OWN: u8 = 0xFF;

    /// Цвет того, кто его ещё не назвал. Зависит только от номера игрока и поэтому у всех одинаков.
    pub fn of(player: PlayerId) -> Self {
        Self::Ready((player.0 % u32::from(Self::READY)) as u8)
    }

    pub(crate) fn encode(self, out: &mut Writer) {
        match self {
            Self::Ready(number) => out.u8(number),
            Self::Own(rgb) => out.u8(Self::OWN).raw(&rgb),
        };
    }

    pub(crate) fn decode(input: &mut Reader) -> Result<Self, DecodeError> {
        match input.u8()? {
            Self::OWN => Ok(Self::Own(input.array()?)),
            number if number < Self::READY => Ok(Self::Ready(number)),
            other => Err(DecodeError::UnknownValue(other)),
        }
    }
}

/// Как состояние выглядит. Уходит один раз отдельной записью, а в [`Status`] стоит только номер.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Look {
    pub title: String,
    /// Номер значка в приложении.
    pub sign: u8,
    pub paint: Paint,
}

impl Look {
    /// Технический потолок формата, как у позывного.
    pub const MAX_TITLE_BYTES: usize = 255;

    /// `None`: это состояние игрок завёл сам.
    pub fn standard(vitals: VitalsId) -> Option<Self> {
        let (title, sign, paint) = match vitals {
            VitalsId::ALIVE => ("Жив", 11, 3),
            VitalsId::WOUNDED => ("Ранен", 2, 2),
            VitalsId::DEAD => ("Мёртв", 14, 0),
            _ => return None,
        };
        Some(Self { title: title.to_owned(), sign, paint: Paint::Ready(paint) })
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u8(self.sign);
        self.paint.encode(&mut out);
        out.block(self.title.as_bytes());
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let (sign, paint) = (input.u8()?, Paint::decode(&mut input)?);
        let title = std::str::from_utf8(input.block()?).map_err(|_| DecodeError::BadText)?;
        if title.len() > Self::MAX_TITLE_BYTES {
            return Err(DecodeError::OutOfRange);
        }
        Ok(Self { title: title.to_owned(), sign, paint })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn look_survives_encoding() {
        for paint in [Paint::Ready(9), Paint::Own([1, 2, 3])] {
            let look = Look { title: "Жду своих".into(), sign: 5, paint };
            assert_eq!(Look::decode(&look.encode()), Ok(look));
        }
    }

    #[test]
    fn own_status_takes_five_bytes() {
        let status = Status { vitals: VitalsId(300), since: Stamp::from_secs(70_000) };
        assert_eq!(status.encode().len(), 5);
        assert_eq!(Status::decode(&status.encode()), Ok(status));
    }

    #[test]
    fn color_outside_the_palette_is_rejected() {
        assert_eq!(Paint::decode(&mut Reader::new(&[10])), Err(DecodeError::UnknownValue(10)));
    }
}
