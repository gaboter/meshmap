use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use meshmap_crypto::Code;
use meshmap_proto::{PlayerId, ServerCard, Stamp};
use meshmap_state::ServerView;
use meshmap_store::{GameId, Store, StoreError};

use crate::snapshot::ServerCardSnapshot;

/// Что о сервере решили на этом телефоне. Остальное телефон узнаёт из записей отряда.
#[derive(Debug, Default, Clone, PartialEq)]
pub(crate) struct ServerChoice {
    /// Подключились сами, по коду или ссылке, и когда.
    own: Option<(ServerCard, Stamp)>,
    /// Этот сервер здесь отключили.
    off: Option<[u8; 32]>,
}

/// Сервер, с которым телефон держит связь.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct CurrentServer {
    pub card: ServerCard,
    /// Кто раздал его отряду.
    pub shared_by: Option<PlayerId>,
}

impl ServerChoice {
    pub fn load(store: &Store, game: GameId) -> Result<Self, StoreError> {
        let own = store.setting(&own_name(game))?.and_then(|text| {
            let (at, code) = text.split_once(' ')?;
            Some((Code::decode(code).ok()?.server?, Stamp::from_secs(at.parse().ok()?)))
        });
        let off = store.setting(&off_name(game))?.and_then(|key| STANDARD.decode(key).ok()?.try_into().ok());
        Ok(Self { own, off })
    }

    pub fn save(&self, store: &Store, game: GameId) -> Result<(), StoreError> {
        let own = self.own.as_ref().map(|(card, at)| {
            format!("{} {}", at.secs(), Code { invite: None, server: Some(card.clone()) }.encode())
        });
        store.set_setting(&own_name(game), own.as_deref())?;
        store.set_setting(&off_name(game), self.off.map(|key| STANDARD.encode(key)).as_deref())
    }

    pub fn forget(store: &Store, game: GameId) -> Result<(), StoreError> {
        Self::default().save(store, game)
    }

    pub fn connect(&mut self, card: ServerCard, at: Stamp) {
        *self = Self { own: Some((card, at)), off: None };
    }

    pub fn disconnect(&mut self, key: [u8; 32]) {
        *self = Self { own: None, off: Some(key) };
    }

    /// Свежее слово отряда важнее моего прежнего: у сервера мог смениться адрес, или его убрал капитан.
    pub fn current(&self, squad: Option<ServerView>, me: PlayerId) -> Option<CurrentServer> {
        let squad = squad.filter(|view| Some(view.note.card.key) != self.off);
        let own = self.own.as_ref().map(|(card, at)| (CurrentServer { card: card.clone(), shared_by: None }, *at));
        let Some(view) = squad else { return own.map(|(server, _)| server) };
        let ServerView { note, author, at } = view;
        match own {
            Some((mut server, connected_at)) if connected_at > at || (note.removed && author == me) => {
                let known = !note.removed && note.card.key == server.card.key;
                server.shared_by = known.then_some(author);
                Some(server)
            }
            _ if note.removed => None,
            _ => Some(CurrentServer { card: note.card, shared_by: Some(author) }),
        }
    }
}

pub(crate) fn show_card(card: &ServerCard) -> ServerCardSnapshot {
    ServerCardSnapshot {
        id: card.key[..8].iter().map(|byte| format!("{byte:02x}")).collect(),
        name: card.name.clone(),
        addresses: card.addresses.clone(),
        key: STANDARD.encode(card.key),
    }
}

fn own_name(game: GameId) -> String {
    format!("server.{}", game.0)
}

fn off_name(game: GameId) -> String {
    format!("server_off.{}", game.0)
}

#[cfg(test)]
mod tests {
    use meshmap_proto::ServerNote;

    use super::*;

    const ME: PlayerId = PlayerId(1);
    const FRIEND: PlayerId = PlayerId(2);

    fn card(key: u8) -> ServerCard {
        ServerCard { key: [key; 32], name: format!("Сервер {key}"), addresses: vec!["http://10.0.0.2".into()] }
    }

    fn word(key: u8, removed: bool, author: PlayerId, at: u32) -> Option<ServerView> {
        Some(ServerView { note: ServerNote { card: card(key), removed }, author, at: Stamp::from_secs(at) })
    }

    fn connected() -> ServerChoice {
        let mut choice = ServerChoice::default();
        choice.connect(card(1), Stamp::from_secs(10));
        choice
    }

    fn key(server: Option<CurrentServer>) -> Option<u8> {
        server.map(|server| server.card.key[0])
    }

    #[test]
    fn squad_server_is_used_until_it_is_switched_off_here() {
        let mut choice = ServerChoice::default();
        assert_eq!(key(choice.current(word(1, false, FRIEND, 5), ME)), Some(1));
        choice.disconnect([1; 32]);
        assert_eq!(choice.current(word(1, false, FRIEND, 5), ME), None);
        assert_eq!(key(choice.current(word(2, false, FRIEND, 6), ME)), Some(2), "новый сервер подключается сам");
    }

    #[test]
    fn captain_removes_the_server_for_everyone() {
        assert_eq!(connected().current(word(1, true, FRIEND, 20), ME), None);
        let mine = connected().current(word(1, true, ME, 20), ME).unwrap();
        assert_eq!((mine.card, mine.shared_by), (card(1), None), "я перестал раздавать, но сам подключён");
    }

    #[test]
    fn choice_survives_a_restart() {
        let store = Store::in_memory().unwrap();
        let game = GameId(7);
        for choice in [connected(), ServerChoice { own: None, off: Some([4; 32]) }] {
            choice.save(&store, game).unwrap();
            assert_eq!(ServerChoice::load(&store, game).unwrap(), choice);
        }
    }
}
