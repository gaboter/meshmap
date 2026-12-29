use meshmap_crypto::{LinkNonce, LinkProof};
use meshmap_proto::{CellKey, DecodeError, PlayerId, Reader, Record, Stamp, Writer};

pub(crate) const PROTOCOL: u8 = 6;

/// Одно сообщение между двумя соседями.
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Frame {
    Hello { protocol: u8, player: PlayerId, nonce: LinkNonce },
    /// Первое доказательство: я из этой игры. Второе: у меня нынешний код отряда.
    Proof { member: LinkProof, code: LinkProof, answer: bool },
    /// Что я уже знаю. Приходит частями, последняя помечена.
    Digest { last: bool, cells: Vec<(CellKey, Stamp)> },
    Records { seq: u16, records: Vec<Record> },
    Ack(u16),
    /// Канал жив. Заодно сосед узнаёт, как сильно его слышно: сам он этого измерить не может.
    Ping { rssi: Option<i8> },
    /// Сообщение не о записях, например часть карты. Сеть его не читает.
    /// Версия 0.2.0 такой кадр пропускает.
    Extra(Vec<u8>),
}

impl Frame {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        match self {
            Self::Hello { protocol, player, nonce } => {
                out.u8(0).u8(*protocol).u32(player.0).raw(nonce);
            }
            Self::Proof { member, code, answer } => {
                out.u8(1).raw(member).raw(code).u8(u8::from(*answer));
            }
            Self::Digest { last, cells } => {
                out.u8(2).u8(u8::from(*last));
                cells.iter().for_each(|(key, stamp)| key.encode(*stamp, &mut out));
            }
            Self::Records { seq, records } => {
                out.u8(3).u16(*seq);
                records.iter().for_each(|record| record.encode(&mut out));
            }
            Self::Ack(seq) => {
                out.u8(4).u16(*seq);
            }
            Self::Ping { rssi } => {
                out.u8(5).u8(rssi.unwrap_or(0) as u8);
            }
            Self::Extra(message) => {
                out.u8(6).raw(message);
            }
        }
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(match input.u8()? {
            0 => Self::Hello { protocol: input.u8()?, player: PlayerId(input.u32()?), nonce: input.array()? },
            1 => Self::Proof { member: input.array()?, code: input.array()?, answer: input.u8()? != 0 },
            2 => Self::Digest { last: input.u8()? != 0, cells: until_end(&mut input, CellKey::decode)? },
            3 => Self::Records { seq: input.u16()?, records: until_end(&mut input, Record::decode)? },
            4 => Self::Ack(input.u16()?),
            5 => Self::Ping { rssi: Some(input.u8()? as i8).filter(|rssi| *rssi != 0) },
            6 => Self::Extra(input.rest().to_vec()),
            other => return Err(DecodeError::UnknownValue(other)),
        })
    }
}

fn until_end<T>(
    input: &mut Reader,
    read: impl Fn(&mut Reader) -> Result<T, DecodeError>,
) -> Result<Vec<T>, DecodeError> {
    let mut items = Vec::new();
    while !input.is_empty() {
        items.push(read(input)?);
    }
    Ok(items)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extra_frame_carries_any_bytes() {
        for message in [vec![], vec![0; 2_042]] {
            let frame = Frame::Extra(message);
            assert_eq!(Frame::decode(&frame.encode()), Ok(frame));
        }
        assert_eq!(Frame::decode(&[7, 1, 2]), Err(DecodeError::UnknownValue(7)), "кадр из будущего пропускаем");
    }
}
