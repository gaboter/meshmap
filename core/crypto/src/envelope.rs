use aes::Aes128;
use ccm::aead::{Aead, KeyInit};
use ccm::consts::{U13, U8};
use ccm::Ccm;
use curve25519_dalek::{MontgomeryPoint, Scalar};
use ed25519_dalek::VerifyingKey;
use hkdf::Hkdf;
use meshmap_proto::SealedKey;
use sha2::Sha256;

use crate::{random_bytes, Identity};

/// Одноразовая пара ключей: ей шифруют копии одного секрета для разных людей.
pub struct Envelope {
    secret: Scalar,
    public: [u8; 32],
}

impl Envelope {
    pub fn new() -> Self {
        let secret = Scalar::from_bytes_mod_order_wide(&random_bytes::<64>());
        Self { secret, public: MontgomeryPoint::mul_base(&secret).to_bytes() }
    }

    pub fn public_key(&self) -> [u8; 32] {
        self.public
    }

    /// `None`: такого ключа у игрока быть не может.
    pub fn seal(&self, recipient: &[u8; 32], secret: &[u8; 32]) -> Option<SealedKey> {
        let shared = VerifyingKey::from_bytes(recipient).ok()?.to_montgomery() * self.secret;
        let sealed = cipher(&shared, &self.public, recipient).encrypt(&NONCE.into(), secret.as_slice()).ok()?;
        sealed.try_into().ok()
    }
}

impl Default for Envelope {
    fn default() -> Self {
        Self::new()
    }
}

/// Достаёт секрет, который зашифровали для этого игрока.
pub fn open_envelope(me: &Identity, envelope: &[u8; 32], sealed: &SealedKey) -> Option<[u8; 32]> {
    let shared = MontgomeryPoint(*envelope) * me.scalar();
    let secret = cipher(&shared, envelope, &me.public_key()).decrypt(&NONCE.into(), sealed.as_slice()).ok()?;
    secret.try_into().ok()
}

/// Ключ на каждую копию новый, поэтому номер может быть одним и тем же.
const NONCE: [u8; 13] = [0; 13];

fn cipher(shared: &MontgomeryPoint, envelope: &[u8; 32], recipient: &[u8; 32]) -> Ccm<Aes128, U8, U13> {
    let mut key = [0; 16];
    Hkdf::<Sha256>::new(Some(b"meshmap/key-change"), shared.as_bytes())
        .expand_multi_info(&[envelope, recipient], &mut key)
        .expect("длина допустима для HKDF");
    Ccm::new(&key.into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_recipient_opens_the_envelope() {
        let (friend, stranger) = (Identity::from_secret(&[1; 32]), Identity::from_secret(&[2; 32]));
        let envelope = Envelope::new();
        let sealed = envelope.seal(&friend.public_key(), &[9; 32]).unwrap();
        assert_eq!(open_envelope(&friend, &envelope.public_key(), &sealed), Some([9; 32]));
        assert_eq!(open_envelope(&stranger, &envelope.public_key(), &sealed), None);
    }
}
