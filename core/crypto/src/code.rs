use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use meshmap_proto::{Reader, ServerCard};

use crate::{Invite, InviteError};

/// Отделяет отряд от сервера. В ссылках этот знак разрешён.
const SERVER_MARK: char = '~';

/// Всё, что бывает в QR-коде и в ссылке: отряд, сервер или то и другое.
///
/// Ссылка это адрес сервера и код после решётки: `http://192.168.1.20:47800/#MESHMAP1:…~…`.
/// То, что стоит после решётки, браузер никуда не отправляет.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Code {
    /// `None`: компьютер ещё без отряда, отряд передаст ему телефон.
    pub invite: Option<Invite>,
    pub server: Option<ServerCard>,
}

impl Code {
    pub fn encode(&self) -> String {
        let mut text = self.invite.as_ref().map(Invite::encode).unwrap_or_default();
        if let Some(server) = &self.server {
            text.push(SERVER_MARK);
            text.push_str(&URL_SAFE_NO_PAD.encode(server.encode()));
        }
        text
    }

    /// Адрес, который можно прислать в мессенджере. `None`: у сервера нет адреса.
    pub fn link(&self) -> Option<String> {
        let address = self.server.as_ref()?.addresses.first()?;
        Some(format!("{address}/#{}", self.encode()))
    }

    pub fn decode(text: &str) -> Result<Self, InviteError> {
        let text = text.trim();
        let code = text.split_once('#').map_or(text, |(_, code)| code);
        let (invite, server) = match code.split_once(SERVER_MARK) {
            Some((invite, server)) => (invite, Some(decode_server(server)?)),
            None => (code, None),
        };
        let invite = if invite.is_empty() && server.is_some() { None } else { Some(Invite::decode(invite)?) };
        Ok(Self { invite, server })
    }
}

fn decode_server(text: &str) -> Result<ServerCard, InviteError> {
    let bytes = URL_SAFE_NO_PAD.decode(text).map_err(|_| InviteError::NotAnInvite)?;
    Ok(ServerCard::decode(&mut Reader::new(&bytes))?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_kind_of_code_survives_the_link() {
        let invite = Invite::first([9; 32], [8; 32], 1_766_600_000, 259_200, "Полигон".into());
        let server = ServerCard { key: [3; 32], name: "Штаб".into(), addresses: vec!["http://10.0.0.2:47800".into()] };
        for invite in [None, Some(invite)] {
            let code = Code { invite, server: Some(server.clone()) };
            assert_eq!(Code::decode(&code.encode()), Ok(code.clone()));
            assert_eq!(Code::decode(&code.link().unwrap()), Ok(code));
        }
    }

    #[test]
    fn foreign_text_is_not_a_code() {
        for text in ["", "https://example.com/#top", "https://example.com/~user", "~!!!"] {
            assert_eq!(Code::decode(text), Err(InviteError::NotAnInvite), "{text}");
        }
    }
}
