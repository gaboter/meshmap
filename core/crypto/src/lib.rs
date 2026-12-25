//! Ключи отряда, личный ключ игрока и код для входа.

mod code;
mod envelope;
mod identity;
mod invite;
mod maps;
mod squad;

pub use code::Code;
pub use envelope::{open_envelope, Envelope};
pub use identity::{fingerprint, player_id, verify, Identity, SIGNATURE_LEN};
pub use invite::{Invite, InviteError};
pub use maps::{MapHash, MapKeys, MapTag};
pub use squad::{LinkNonce, LinkProof, SquadKeys};

pub fn random_bytes<const N: usize>() -> [u8; N] {
    let mut bytes = [0; N];
    getrandom::getrandom(&mut bytes).expect("система не дала случайных чисел");
    bytes
}
