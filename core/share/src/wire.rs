use meshmap_crypto::MapTag;
use meshmap_proto::{DecodeError, Reader, Stamp, Writer};

/// Столько байт файла в одной части. Вместе с заголовками выходит ровно четыре пакета Bluetooth по 512.
pub(crate) const PART_BYTES: usize = 2_000;
/// Столько частей сосед может попросить сразу, и столько ждёт отправки к одному соседу.
pub(crate) const MAX_WINDOW: usize = 16;

/// Сообщение соседу. Содержимое предложения и частей закрыто ключом отряда.
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Message {
    Offer(Vec<u8>),
    /// Предложение дошло, повторять не надо.
    Heard { tag: MapTag, created: Stamp },
    Ask { tag: MapTag, parts: Vec<u32> },
    Part { tag: MapTag, part: u32, sealed: Vec<u8> },
}

impl Message {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        match self {
            Self::Offer(sealed) => {
                out.u8(0).raw(sealed);
            }
            Self::Heard { tag, created } => {
                out.u8(1).raw(tag).u32(created.secs());
            }
            Self::Ask { tag, parts } => {
                out.u8(2).raw(tag);
                parts.iter().for_each(|part| {
                    out.u32(*part);
                });
            }
            Self::Part { tag, part, sealed } => {
                out.u8(3).raw(tag).u32(*part).raw(sealed);
            }
        }
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(match input.u8()? {
            0 => Self::Offer(input.rest().to_vec()),
            1 => Self::Heard { tag: input.array()?, created: Stamp::from_secs(input.u32()?) },
            2 => {
                let tag = input.array()?;
                let mut parts = Vec::new();
                while !input.is_empty() && parts.len() < MAX_WINDOW {
                    parts.push(input.u32()?);
                }
                Self::Ask { tag, parts }
            }
            3 => Self::Part { tag: input.array()?, part: input.u32()?, sealed: input.rest().to_vec() },
            other => return Err(DecodeError::UnknownValue(other)),
        })
    }
}

#[cfg(test)]
mod tests {
    use meshmap_crypto::MapKeys;

    use super::*;

    #[test]
    fn messages_survive_encoding_and_broken_bytes() {
        let tag = [7; 8];
        for message in [
            Message::Offer(vec![1; 90]),
            Message::Heard { tag, created: Stamp::from_secs(5) },
            Message::Ask { tag, parts: vec![0, 70_000] },
            Message::Part { tag, part: 3, sealed: vec![9; 40] },
        ] {
            let bytes = message.encode();
            assert_eq!(Message::decode(&bytes), Ok(message));
            (0..bytes.len()).for_each(|length| drop(Message::decode(&bytes[..length])));
        }
    }

    #[test]
    fn part_fills_four_bluetooth_packets() {
        let sealed = vec![0; PART_BYTES + MapKeys::OVERHEAD];
        let frame = 1 + Message::Part { tag: [0; 8], part: 0, sealed }.encode().len();
        assert_eq!(frame.div_ceil(511), 4);
    }
}
