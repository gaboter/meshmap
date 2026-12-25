use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use hmac::{Hmac, Mac};
use sha2::Sha256;

use crate::random_bytes;

const NONCE: usize = 12;
const TAG: usize = 16;

/// Отпечаток файла карты.
pub type MapHash = [u8; 32];
/// Имя карты в эфире. По нему чужой не узнает, что за файл передают.
pub type MapTag = [u8; 8];

/// Закрывает карты, которыми делятся по Bluetooth: 12 случайных байт, AES-256-GCM и метка.
pub struct MapKeys {
    cipher: Aes256Gcm,
    names: [u8; 32],
}

impl MapKeys {
    /// Насколько закрытое длиннее открытого.
    pub const OVERHEAD: usize = NONCE + TAG;

    pub(crate) fn new(key: [u8; 32], names: [u8; 32]) -> Self {
        Self { cipher: Aes256Gcm::new(&key.into()), names }
    }

    pub fn tag(&self, map: &MapHash) -> MapTag {
        let mut mac = <Hmac<Sha256> as Mac>::new_from_slice(&self.names).expect("HMAC берёт ключ любой длины");
        mac.update(map);
        mac.finalize().into_bytes()[..8].try_into().expect("HMAC-SHA256 длиннее 8 байт")
    }

    /// `context` не передаётся, но открыть можно только с таким же.
    pub fn seal(&self, plain: &[u8], context: &[u8]) -> Vec<u8> {
        // Одну часть могут закрыть разные телефоны, общего счётчика у них нет. Случайных номеров хватает:
        // повтор вероятен только после миллиардов частей под одним кодом отряда.
        let nonce: [u8; NONCE] = random_bytes();
        let sealed = self
            .cipher
            .encrypt(Nonce::from_slice(&nonce), Payload { msg: plain, aad: context })
            .expect("AES-GCM не закрывает только десятки гигабайт сразу");
        [&nonce[..], &sealed].concat()
    }

    /// `None`: код отряда другой или данные подменены.
    pub fn open(&self, sealed: &[u8], context: &[u8]) -> Option<Vec<u8>> {
        let (nonce, sealed) = sealed.split_at_checked(NONCE)?;
        self.cipher.decrypt(Nonce::from_slice(nonce), Payload { msg: sealed, aad: context }).ok()
    }
}

#[cfg(test)]
mod tests {
    use crate::SquadKeys;

    #[test]
    fn part_opens_only_in_its_place_and_squad() {
        let (own, other) = (SquadKeys::derive(&[1; 32]), SquadKeys::derive(&[2; 32]));
        let sealed = own.maps().seal(b"part", b"map 5");
        assert_eq!(own.maps().open(&sealed, b"map 5").as_deref(), Some(&b"part"[..]));
        assert_eq!(own.maps().open(&sealed, b"map 6"), None);
        assert_eq!(other.maps().open(&sealed, b"map 5"), None);
        assert_ne!(sealed, own.maps().seal(b"part", b"map 5"), "номер каждый раз новый");
        for length in 0..sealed.len() {
            assert_eq!(own.maps().open(&sealed[..length], b"map 5"), None);
        }
        assert_ne!(own.maps().tag(&[7; 32]), other.maps().tag(&[7; 32]));
    }
}
