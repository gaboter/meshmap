use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use meshmap_proto::{DecodeError, Reader, Writer};
use thiserror::Error;

const PREFIX: &str = "MESHMAP";
/// Первый код отряда.
const FIRST: u32 = 1;
/// Код после смены: к нему добавлен ключ сети, по которому телефоны находят друг друга.
const CHANGED: u32 = 2;

/// То, что лежит в QR-коде отряда.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Invite {
    pub secret: [u8; 32],
    /// Открытый ключ создателя отряда.
    pub founder: [u8; 32],
    /// Начало игры, секунды Unix. От него отсчитывается время записей.
    pub starts_at: u32,
    pub duration_secs: u32,
    pub name: String,
    /// Который это код по счёту. Меняется, когда капитан меняет код.
    pub epoch: u16,
    /// Самый первый секрет отряда. Он один на всю игру, читать данные игры по нему нельзя.
    pub network: [u8; 32],
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Error)]
pub enum InviteError {
    #[error("это не код отряда")]
    NotAnInvite,
    #[error("код сделан в более новой версии")]
    NewerVersion,
}

impl From<DecodeError> for InviteError {
    fn from(_: DecodeError) -> Self {
        Self::NotAnInvite
    }
}

impl Invite {
    pub fn ends_at(&self) -> u64 {
        u64::from(self.starts_at) + u64::from(self.duration_secs)
    }

    /// Код новой игры.
    pub fn first(secret: [u8; 32], founder: [u8; 32], starts_at: u32, duration_secs: u32, name: String) -> Self {
        Self { secret, founder, starts_at, duration_secs, name, epoch: 0, network: secret }
    }

    /// Та же игра, даже если код с тех пор сменился.
    pub fn is_same_game(&self, other: &Invite) -> bool {
        (self.network, self.founder) == (other.network, other.founder)
    }

    pub fn encode(&self) -> String {
        let mut out = Writer::new();
        out.raw(&self.secret)
            .raw(&self.founder)
            .u32(self.starts_at)
            .u32(self.duration_secs)
            .block(self.name.as_bytes());
        let version = if self.epoch == 0 { FIRST } else { CHANGED };
        if version == CHANGED {
            out.u16(self.epoch).raw(&self.network);
        }
        format!("{PREFIX}{version}:{}", URL_SAFE_NO_PAD.encode(out.finish()))
    }

    pub fn decode(text: &str) -> Result<Self, InviteError> {
        let (version, body) = text
            .trim()
            .strip_prefix(PREFIX)
            .and_then(|rest| rest.split_once(':'))
            .ok_or(InviteError::NotAnInvite)?;
        let version = version.parse::<u32>().map_err(|_| InviteError::NotAnInvite)?;
        if version > CHANGED {
            return Err(InviteError::NewerVersion);
        }
        let bytes = URL_SAFE_NO_PAD.decode(body).map_err(|_| InviteError::NotAnInvite)?;
        let mut input = Reader::new(&bytes);
        let first = Self::first(
            input.array()?,
            input.array()?,
            input.u32()?,
            input.u32()?,
            String::from_utf8(input.block()?.to_vec()).map_err(|_| InviteError::NotAnInvite)?,
        );
        match version {
            FIRST => Ok(first),
            CHANGED => Ok(Self { epoch: input.u16()?, network: input.array()?, ..first }),
            _ => Err(InviteError::NotAnInvite),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invite_survives_encoding() {
        let first = Invite::first([9; 32], [8; 32], 1_766_600_000, 259_200, "Полигон".into());
        let changed = Invite { secret: [7; 32], epoch: 2, ..first.clone() };
        assert!(first.is_same_game(&changed));
        for invite in [first, changed] {
            assert_eq!(Invite::decode(&invite.encode()), Ok(invite));
        }
    }

    #[test]
    fn foreign_codes_are_told_apart() {
        assert_eq!(Invite::decode("https://example.com"), Err(InviteError::NotAnInvite));
        assert_eq!(Invite::decode("MESHMAP1:!!!"), Err(InviteError::NotAnInvite));
        assert_eq!(Invite::decode("MESHMAP3:AAAA"), Err(InviteError::NewerVersion));
    }
}
