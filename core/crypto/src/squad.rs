use aes::Aes128;
use ccm::aead::{Aead, KeyInit, Payload};
use ccm::consts::{U13, U8};
use ccm::Ccm;
use hkdf::Hkdf;
use hmac::{Hmac, Mac};
use meshmap_proto::{CellKey, PlayerId, Record, Stamp, Writer};
use sha2::Sha256;

use crate::MapKeys;

pub type LinkNonce = [u8; 16];
pub type LinkProof = [u8; 16];

type RecordCipher = Ccm<Aes128, U8, U13>;

/// Всё, что выводится из секрета отряда. Сам секрет знают только те, кто отсканировал код.
pub struct SquadKeys {
    cipher: RecordCipher,
    link: [u8; 32],
    service: [u8; 16],
    tag: [u8; 4],
    files: [u8; 32],
    maps: MapKeys,
}

impl SquadKeys {
    pub fn derive(secret: &[u8; 32]) -> Self {
        let source = Hkdf::<Sha256>::new(Some(b"meshmap/1"), secret);
        let record: [u8; 16] = expand(&source, b"record");
        Self {
            cipher: RecordCipher::new(&record.into()),
            link: expand(&source, b"link"),
            service: expand(&source, b"service"),
            tag: expand(&source, b"tag"),
            files: expand(&source, b"files"),
            maps: MapKeys::new(expand(&source, b"maps"), expand(&source, b"map names")),
        }
    }

    /// Идентификатор, по которому свои находят друг друга в Bluetooth.
    pub fn service_uuid(&self) -> [u8; 16] {
        let mut uuid = self.service;
        uuid[6] = (uuid[6] & 0x0F) | 0x40;
        uuid[8] = (uuid[8] & 0x3F) | 0x80;
        uuid
    }

    /// Отпечаток: по нему сравнивают ключи, не показывая их.
    pub fn tag(&self) -> [u8; 4] {
        self.tag
    }

    /// Ключ AES-256 для того, что ходит между телефоном и сервером мимо записей: карт и журналов.
    pub fn files_key(&self) -> &[u8; 32] {
        &self.files
    }

    /// Для карт, которыми делятся по Bluetooth.
    pub fn maps(&self) -> &MapKeys {
        &self.maps
    }

    pub fn seal(&self, key: CellKey, stamp: Stamp, plain: &[u8]) -> Record {
        let header = header(key, stamp);
        let sealed = self
            .cipher
            .encrypt(&nonce(key, stamp).into(), Payload { msg: plain, aad: &header })
            .expect("запись короче предела CCM");
        Record { key, stamp, sealed }
    }

    /// `None`: запись чужая или испорчена.
    pub fn open(&self, record: &Record) -> Option<Vec<u8>> {
        let header = header(record.key, record.stamp);
        self.cipher
            .decrypt(&nonce(record.key, record.stamp).into(), Payload { msg: &record.sealed, aad: &header })
            .ok()
    }

    /// Доказательство знания ключа. Привязано к обоим случайным числам, поэтому повтор не поможет.
    pub fn link_proof(&self, prover: PlayerId, own: &LinkNonce, peer: &LinkNonce) -> LinkProof {
        let tag = self.link_mac(prover, own, peer).finalize().into_bytes();
        tag[..16].try_into().expect("HMAC-SHA256 длиннее 16 байт")
    }

    pub fn check_link_proof(&self, prover: PlayerId, own: &LinkNonce, peer: &LinkNonce, proof: &LinkProof) -> bool {
        self.link_mac(prover, own, peer).verify_truncated_left(proof).is_ok()
    }

    fn link_mac(&self, prover: PlayerId, own: &LinkNonce, peer: &LinkNonce) -> Hmac<Sha256> {
        let mut mac = <Hmac<Sha256> as Mac>::new_from_slice(&self.link).expect("HMAC берёт ключ любой длины");
        mac.update(&prover.0.to_be_bytes());
        mac.update(own);
        mac.update(peer);
        mac
    }
}

fn expand<const N: usize>(source: &Hkdf<Sha256>, label: &[u8]) -> [u8; N] {
    let mut out = [0; N];
    source.expand(label, &mut out).expect("длина допустима для HKDF");
    out
}

fn header(key: CellKey, stamp: Stamp) -> Vec<u8> {
    let mut out = Writer::new();
    key.encode(stamp, &mut out);
    out.finish()
}

/// Стойкость CCM держится на том, что пара «ячейка + время» никогда не повторяется
/// с разными данными. За этим следит тот, кто выдаёт время записям.
fn nonce(key: CellKey, stamp: Stamp) -> [u8; 13] {
    let mut out = [0; 13];
    out[0] = key.kind as u8;
    out[1..5].copy_from_slice(&key.author.0.to_be_bytes());
    out[5..7].copy_from_slice(&key.slot.to_be_bytes());
    out[7..11].copy_from_slice(&stamp.secs().to_be_bytes());
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshmap_proto::{CellKind, SEAL_LEN};

    fn key() -> CellKey {
        CellKey::single(PlayerId(7), CellKind::Position)
    }

    #[test]
    fn only_the_same_squad_can_read() {
        let (own, other) = (SquadKeys::derive(&[1; 32]), SquadKeys::derive(&[2; 32]));
        let record = own.seal(key(), Stamp::from_secs(5), b"secret");
        assert_eq!(record.sealed.len(), b"secret".len() + SEAL_LEN);
        assert_eq!(own.open(&record).as_deref(), Some(&b"secret"[..]));
        assert_eq!(other.open(&record), None);
        assert_ne!(own.service_uuid(), other.service_uuid());
    }

    #[test]
    fn header_cannot_be_changed() {
        let keys = SquadKeys::derive(&[1; 32]);
        let mut record = keys.seal(key(), Stamp::from_secs(5), b"secret");
        record.stamp = record.stamp.next();
        assert_eq!(keys.open(&record), None);
    }

    #[test]
    fn link_proof_is_bound_to_both_nonces() {
        let keys = SquadKeys::derive(&[1; 32]);
        let proof = keys.link_proof(PlayerId(1), &[3; 16], &[4; 16]);
        assert!(keys.check_link_proof(PlayerId(1), &[3; 16], &[4; 16], &proof));
        assert!(!keys.check_link_proof(PlayerId(2), &[3; 16], &[4; 16], &proof));
        assert!(!keys.check_link_proof(PlayerId(1), &[4; 16], &[3; 16], &proof));
    }
}
