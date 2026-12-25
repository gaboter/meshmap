use crate::{DecodeError, Reader, Writer};

/// Как найти сервер отряда. Лежит в коде, в ссылке и в записи, которой его раздают отряду.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerCard {
    /// Случайный ключ этого компьютера. По нему узнают тот же сервер, когда адрес сменился,
    /// и им закрывают код отряда, который телефон передаёт компьютеру.
    pub key: [u8; 32],
    pub name: String,
    /// Адреса вида `http://192.168.1.20:47800`, пробуют по порядку.
    pub addresses: Vec<String>,
}

impl ServerCard {
    /// Больше честному серверу не нужно, а чужая запись не должна занимать сеть.
    const MAX_ADDRESSES: usize = 8;
    const MAX_TEXT: usize = 200;

    fn encode_to(&self, out: &mut Writer) {
        out.raw(&self.key).block(self.name.as_bytes()).u8(self.addresses.len() as u8);
        self.addresses.iter().for_each(|address| {
            out.block(address.as_bytes());
        });
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        self.encode_to(&mut out);
        out.finish()
    }

    pub fn decode(input: &mut Reader) -> Result<Self, DecodeError> {
        let key = input.array()?;
        let name = text(input)?;
        let count = usize::from(input.u8()?);
        if count > Self::MAX_ADDRESSES {
            return Err(DecodeError::OutOfRange);
        }
        let addresses = (0..count).map(|_| text(input)).collect::<Result<_, _>>()?;
        Ok(Self { key, name, addresses })
    }
}

/// «У отряда такой-то сервер» или «этого сервера больше нет».
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerNote {
    pub card: ServerCard,
    pub removed: bool,
}

impl ServerNote {
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u8(u8::from(self.removed));
        self.card.encode_to(&mut out);
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        Ok(Self { removed: input.u8()? != 0, card: ServerCard::decode(&mut input)? })
    }
}

fn text(input: &mut Reader) -> Result<String, DecodeError> {
    let bytes = input.block()?;
    if bytes.len() > ServerCard::MAX_TEXT {
        return Err(DecodeError::OutOfRange);
    }
    std::str::from_utf8(bytes).map(str::to_owned).map_err(|_| DecodeError::BadText)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn note_survives_encoding() {
        let card = ServerCard { key: [5; 32], name: "Штаб".into(), addresses: vec!["http://10.0.0.2:47800".into()] };
        let note = ServerNote { card, removed: true };
        assert_eq!(ServerNote::decode(&note.encode()), Ok(note));
    }

    #[test]
    fn oversized_note_is_rejected() {
        let card = ServerCard { key: [5; 32], name: "Ш".repeat(200), addresses: Vec::new() };
        assert_eq!(ServerNote::decode(&ServerNote { card, removed: false }.encode()), Err(DecodeError::OutOfRange));
    }
}
