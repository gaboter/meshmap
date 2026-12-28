use crate::{DecodeError, PlayerId, Reader, Writer};

/// Секрет отряда, который прочитает только один игрок.
pub type SealedKey = [u8; 40];

/// Новый код отряда. Сам код лежит здесь зашифрованным для каждого, кто остаётся.
///
/// В большом отряде такая запись не поместилась бы в один кадр, поэтому она делится на части.
/// У частей разные только [`KeyChange::keys`], и каждую можно проверить и применить без остальных.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct KeyChange {
    /// Ключ того, кто сменил код. Его профиль мог до нас не дойти.
    pub public_key: [u8; 32],
    /// Который это код по счёту. Первый, из QR создателя, нулевой.
    pub epoch: u16,
    /// По отпечатку видно, какому коду принадлежит запись, хотя самого кода не видно.
    pub tag: [u8; 4],
    /// Одноразовый открытый ключ, которым зашифрованы все копии.
    pub ephemeral: [u8; 32],
    /// Сколько всего частей. Пока пришли не все, отсутствие моего ключа ничего не значит.
    pub parts: u16,
    /// Все исключённые, включая прежних.
    pub removed: Vec<PlayerId>,
    pub keys: Vec<(PlayerId, SealedKey)>,
}

impl KeyChange {
    /// Ключей в одной части. Такая часть занимает около 4,5 КБ и по Bluetooth проходит за доли секунды.
    pub const KEYS_PER_PART: usize = 100;

    /// Есть ли в этой части ключ для игрока.
    pub fn key_for(&self, player: PlayerId) -> Option<&SealedKey> {
        self.keys.iter().find(|(id, _)| *id == player).map(|(_, key)| key)
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.raw(&self.public_key).u16(self.epoch).raw(&self.tag).raw(&self.ephemeral).u16(self.parts);
        out.u16(self.removed.len() as u16);
        self.removed.iter().for_each(|player| {
            out.u32(player.0);
        });
        out.u16(self.keys.len() as u16);
        self.keys.iter().for_each(|(player, key)| {
            out.u32(player.0).raw(key);
        });
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let (public_key, epoch, tag) = (input.array()?, input.u16()?, input.array()?);
        let (ephemeral, parts) = (input.array()?, input.u16()?);
        let removed = (0..input.u16()?).map(|_| input.u32().map(PlayerId)).collect::<Result<_, _>>()?;
        let keys = (0..input.u16()?)
            .map(|_| Ok((PlayerId(input.u32()?), input.array()?)))
            .collect::<Result<_, DecodeError>>()?;
        Ok(Self { public_key, epoch, tag, ephemeral, parts, removed, keys })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn key_change_survives_encoding() {
        let change = KeyChange {
            public_key: [1; 32],
            epoch: 3,
            tag: [2; 4],
            ephemeral: [3; 32],
            parts: 2,
            removed: vec![PlayerId(9)],
            keys: vec![(PlayerId(1), [4; 40]), (PlayerId(2), [5; 40])],
        };
        let bytes = change.encode();
        assert_eq!(KeyChange::decode(&bytes), Ok(change));
        assert!((0..bytes.len()).all(|end| KeyChange::decode(&bytes[..end]).is_err()));
    }
}
