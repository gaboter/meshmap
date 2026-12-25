//! «Запечатано» из `docs/SERVER_PROTOCOL.md`: 12 случайных байт, AES-256-GCM и метка.

use aes_gcm::aead::{Aead, Payload};
use aes_gcm::{Aes256Gcm, KeyInit, Nonce};
use meshmap_crypto::random_bytes;

const NONCE: usize = 12;
const TAG: usize = 16;
/// Файл уходит частями такого размера, чтобы не держать его в памяти целиком.
pub const PART_BYTES: usize = 1024 * 1024;

pub struct Seal(Aes256Gcm);

impl Seal {
    pub fn new(key: &[u8; 32]) -> Self {
        Self(Aes256Gcm::new(key.into()))
    }

    pub fn close(&self, plain: &[u8]) -> Vec<u8> {
        self.close_with(plain, &[])
    }

    /// `None`: ключ не тот или данные испорчены.
    pub fn open(&self, sealed: &[u8]) -> Option<Vec<u8>> {
        self.open_with(sealed, &[])
    }

    /// Часть файла вместе со своей длиной. Номер и признак конца защищены, поэтому обрезать файл
    /// или поменять части местами незаметно не выйдет.
    pub fn close_part(&self, number: u32, last: bool, plain: &[u8]) -> Vec<u8> {
        let sealed = self.close_with(plain, &part_context(number, last));
        [&(sealed.len() as u32).to_be_bytes()[..], &sealed].concat()
    }

    pub fn open_part(&self, number: u32, last: bool, sealed: &[u8]) -> Option<Vec<u8>> {
        self.open_with(sealed, &part_context(number, last))
    }

    fn close_with(&self, plain: &[u8], context: &[u8]) -> Vec<u8> {
        let nonce: [u8; NONCE] = random_bytes();
        let sealed = self
            .0
            .encrypt(Nonce::from_slice(&nonce), Payload { msg: plain, aad: context })
            .expect("AES-GCM не закрывает только десятки гигабайт сразу");
        [&nonce[..], &sealed].concat()
    }

    fn open_with(&self, sealed: &[u8], context: &[u8]) -> Option<Vec<u8>> {
        if sealed.len() < NONCE + TAG {
            return None;
        }
        let (nonce, sealed) = sealed.split_at(NONCE);
        self.0.decrypt(Nonce::from_slice(nonce), Payload { msg: sealed, aad: context }).ok()
    }
}

/// На сколько частей делится файл в `plain` байт. Пустой файл это одна пустая часть.
pub fn count_parts(plain: u64) -> u32 {
    plain.div_ceil(PART_BYTES as u64).max(1) as u32
}

/// Сколько байт пойдёт по сети за файл в `plain` байт.
pub fn sealed_size(plain: u64) -> u64 {
    plain + u64::from(count_parts(plain)) * (4 + NONCE + TAG) as u64
}

fn part_context(number: u32, last: bool) -> [u8; 5] {
    let [a, b, c, d] = number.to_be_bytes();
    [a, b, c, d, last.into()]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_right_key_opens() {
        let sealed = Seal::new(&[1; 32]).close(b"secret");
        assert_eq!(Seal::new(&[1; 32]).open(&sealed).as_deref(), Some(&b"secret"[..]));
        assert_eq!(Seal::new(&[2; 32]).open(&sealed), None);
        assert_eq!(Seal::new(&[1; 32]).open(&sealed[..20]), None);
    }

    #[test]
    fn parts_cannot_be_swapped_or_cut() {
        let seal = Seal::new(&[1; 32]);
        let part = seal.close_part(3, false, b"map");
        assert_eq!(part.len() as u64, sealed_size(3));
        assert!(seal.open_part(3, false, &part[4..]).is_some());
        assert!(seal.open_part(2, false, &part[4..]).is_none());
        assert!(seal.open_part(3, true, &part[4..]).is_none());
    }
}
