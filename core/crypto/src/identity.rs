use curve25519_dalek::Scalar;
use ed25519_dalek::{Signature, Signer, SigningKey, VerifyingKey};
use meshmap_proto::PlayerId;
use sha2::{Digest, Sha256};

pub const SIGNATURE_LEN: usize = Signature::BYTE_SIZE;

/// Личная пара ключей. На каждую игру своя, поэтому по ней нельзя узнать человека в другой игре.
pub struct Identity {
    key: SigningKey,
    id: PlayerId,
}

impl Identity {
    pub fn from_secret(secret: &[u8; 32]) -> Self {
        let key = SigningKey::from_bytes(secret);
        let id = player_id(key.verifying_key().as_bytes());
        Self { key, id }
    }

    pub fn id(&self) -> PlayerId {
        self.id
    }

    pub fn public_key(&self) -> [u8; 32] {
        self.key.verifying_key().to_bytes()
    }

    pub(crate) fn scalar(&self) -> Scalar {
        self.key.to_scalar()
    }

    pub fn sign(&self, message: &[u8]) -> [u8; SIGNATURE_LEN] {
        self.key.sign(message).to_bytes()
    }
}

/// Проверяет подпись и то, что ключ принадлежит именно этому игроку.
pub fn verify(author: PlayerId, public_key: &[u8; 32], message: &[u8], signature: &[u8; SIGNATURE_LEN]) -> bool {
    player_id(public_key) == author
        && VerifyingKey::from_bytes(public_key)
            .and_then(|key| key.verify_strict(message, &Signature::from_bytes(signature)))
            .is_ok()
}

pub fn player_id(public_key: &[u8; 32]) -> PlayerId {
    PlayerId(u32::from_be_bytes(fingerprint(public_key)))
}

/// Первые байты SHA-256.
pub fn fingerprint<const N: usize>(data: &[u8]) -> [u8; N] {
    Sha256::digest(data)[..N].try_into().expect("SHA-256 даёт 32 байта")
}
