use crate::{DecodeError, Position, Reader, Writer};

/// Код подлинности, который шифрование добавляет к данным.
pub const SEAL_LEN: usize = 8;

/// Номер игрока: первые байты отпечатка его открытого ключа. Свой на каждую игру.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct PlayerId(pub u32);

/// Секунды от начала игры. Трёх байт хватает на 194 дня.
#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct Stamp(u32);

impl Stamp {
    pub const MAX: Stamp = Stamp(0x00FF_FFFF);

    pub fn from_secs(secs: u32) -> Self {
        Self(secs.min(Self::MAX.0))
    }

    pub fn secs(self) -> u32 {
        self.0
    }

    pub fn next(self) -> Self {
        Self::from_secs(self.0 + 1)
    }

    pub fn plus(self, secs: u32) -> Self {
        Self::from_secs(self.0.saturating_add(secs))
    }

    /// Сколько секунд прошло с `earlier`. Для более поздней отметки ноль.
    pub fn since(self, earlier: Stamp) -> u32 {
        self.0.saturating_sub(earlier.0)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
#[repr(u8)]
pub enum CellKind {
    Status = 0,
    Marker = 1,
    Extension = 2,
    Position = 3,
    Profile = 4,
    /// «Этот игрок соединился со мной тогда-то». Себе время входа никто не назначает.
    Vouch = 5,
    /// Рисунок своей метки.
    Picture = 7,
    /// Сервер отряда. Действует самая свежая запись, кто бы её ни сделал.
    Server = 8,
    /// Новый код отряда, отдельно зашифрованный для каждого, кто остаётся. Большому отряду он уходит частями.
    // Номер 6 был у прежней смены кода, которая шла одной записью.
    KeyChange = 9,
    /// Вид одного состояния: своего или переделанного.
    Look = 10,
    /// Частота обмена отряда. Действует самая свежая запись.
    Pace = 11,
}

impl CellKind {
    /// Таких ячеек у игрока бывает много, их различает номер.
    fn has_slot(self) -> bool {
        matches!(self, Self::Marker | Self::Extension | Self::Vouch | Self::Picture | Self::KeyChange | Self::Look)
    }

    /// Длина зашифрованных данных, если она у всех записей этого вида одна. Тогда по сети она не идёт.
    fn fixed_len(self) -> Option<usize> {
        matches!(self, Self::Position).then_some(Position::LEN + SEAL_LEN)
    }
}

impl TryFrom<u8> for CellKind {
    type Error = DecodeError;

    fn try_from(value: u8) -> Result<Self, DecodeError> {
        match value {
            0 => Ok(Self::Status),
            1 => Ok(Self::Marker),
            2 => Ok(Self::Extension),
            3 => Ok(Self::Position),
            4 => Ok(Self::Profile),
            5 => Ok(Self::Vouch),
            7 => Ok(Self::Picture),
            8 => Ok(Self::Server),
            9 => Ok(Self::KeyChange),
            10 => Ok(Self::Look),
            11 => Ok(Self::Pace),
            other => Err(DecodeError::UnknownValue(other)),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct CellKey {
    pub author: PlayerId,
    pub kind: CellKind,
    pub slot: u16,
}

impl CellKey {
    pub fn single(author: PlayerId, kind: CellKind) -> Self {
        Self { author, kind, slot: 0 }
    }

    pub fn encode(&self, stamp: Stamp, out: &mut Writer) {
        out.u8(self.kind as u8).u32(self.author.0);
        if self.kind.has_slot() {
            out.u16(self.slot);
        }
        out.u24(stamp.secs());
    }

    pub fn decode(input: &mut Reader) -> Result<(Self, Stamp), DecodeError> {
        let kind = CellKind::try_from(input.u8()?)?;
        let author = PlayerId(input.u32()?);
        let slot = if kind.has_slot() { input.u16()? } else { 0 };
        Ok((Self { author, kind, slot }, Stamp(input.u24()?)))
    }
}

/// Ячейка в том виде, в котором она идёт по сети: заголовок открыт, данные зашифрованы.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Record {
    pub key: CellKey,
    pub stamp: Stamp,
    pub sealed: Vec<u8>,
}

impl Record {
    pub fn encode(&self, out: &mut Writer) {
        self.key.encode(self.stamp, out);
        match self.key.kind.fixed_len() {
            Some(length) => {
                debug_assert_eq!(self.sealed.len(), length);
                out.raw(&self.sealed);
            }
            None => {
                out.block(&self.sealed);
            }
        }
    }

    pub fn decode(input: &mut Reader) -> Result<Self, DecodeError> {
        let (key, stamp) = CellKey::decode(input)?;
        let sealed = match key.kind.fixed_len() {
            Some(length) => input.raw(length)?,
            None => input.block()?,
        };
        Ok(Self { key, stamp, sealed: sealed.to_vec() })
    }

    pub fn encoded_len(&self) -> usize {
        let slot = if self.key.kind.has_slot() { 2 } else { 0 };
        let length = if self.key.kind.fixed_len().is_some() { 0 } else { 2 };
        1 + 4 + slot + 3 + length + self.sealed.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn record_survives_encoding() {
        for kind in [CellKind::Position, CellKind::Marker] {
            let slot = if kind.has_slot() { 7 } else { 0 };
            let record = Record {
                key: CellKey { author: PlayerId(0xDEAD_BEEF), kind, slot },
                stamp: Stamp::from_secs(70_000),
                sealed: vec![1; kind.fixed_len().unwrap_or(3)],
            };
            let mut out = Writer::new();
            record.encode(&mut out);
            let bytes = out.finish();
            assert_eq!(bytes.len(), record.encoded_len());
            assert_eq!(Record::decode(&mut Reader::new(&bytes)), Ok(record));
        }
    }

    #[test]
    fn position_record_takes_24_bytes() {
        let key = CellKey::single(PlayerId(1), CellKind::Position);
        let record = Record { key, stamp: Stamp::from_secs(1), sealed: vec![0; Position::LEN + SEAL_LEN] };
        assert_eq!(record.encoded_len(), 24);
    }

    #[test]
    fn broken_bytes_never_panic() {
        let mut seed = 1u32;
        for length in 0..200 {
            let bytes: Vec<u8> = (0..length)
                .map(|_| {
                    seed = seed.wrapping_mul(1_103_515_245).wrapping_add(12_345);
                    (seed >> 16) as u8
                })
                .collect();
            let _ = Record::decode(&mut Reader::new(&bytes));
        }
    }
}
