//! Порядок в отряде: кто когда вошёл, кто капитан и какой код сейчас действует.

use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, HashSet};

use meshmap_crypto::{open_envelope, random_bytes, Envelope, SquadKeys};
use meshmap_proto::{CellKey, CellKind, KeyChange, PlayerId, Record, SealedKey, Stamp};

use crate::captain::{elect, Member, SILENCE_SECS};
use crate::world::{Body, World};

/// Что нового известно о коде отряда.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum KeyNews {
    Nothing,
    /// Капитан сменил код и прислал его мне.
    Fresh { secret: [u8; 32], epoch: u16 },
    /// Код сменился, а мне его не прислали.
    LockedOut,
    /// Пока меня не было, код сменил кто-то другой. Я капитан, поэтому выпускаю общий.
    Rival { removed: Vec<PlayerId> },
}

/// Новый код вместе с записями, которые разнесут его по отряду.
pub struct NewCode {
    pub secret: [u8; 32],
    pub epoch: u16,
    pub records: Vec<Record>,
}

/// Чем меньше, тем раньше вошёл.
type Rank = (Stamp, PlayerId);

impl World {
    pub fn epoch(&self) -> u16 {
        self.epoch
    }

    pub fn captain(&self, now: Stamp) -> Option<PlayerId> {
        self.captain_among(&self.entries(), now)
    }

    /// Первый, кто соединился с новичком, должен записать время его входа.
    pub fn needs_vouch(&self, player: PlayerId) -> bool {
        player != self.founder
            && self.profile_of(player).is_some()
            && !self.cells.values().any(|cell| matches!(&cell.body, Body::Vouch(vouch) if vouch.newcomer == player))
    }

    pub fn key_news(&self, now: Stamp) -> KeyNews {
        let entries = self.entries();
        let Some(captain) = self.captain_among(&entries, now) else { return KeyNews::Nothing };
        let rank = |player| self.rank(&entries, player);
        let current_author = self.changes().find(|(_, _, change)| self.is_current(change)).map(|(author, ..)| author);
        let has_right = |author| rank(author) <= rank(captain) && !self.removed.contains(&author);

        let others = || self.changes().filter(|(author, _, change)| *author != self.me() && !self.is_current(change));
        let newest = others()
            .filter(|(author, _, change)| {
                let outranks = change.epoch == self.epoch && current_author.is_some_and(|mine| rank(*author) < rank(mine));
                (change.epoch > self.epoch || outranks) && (has_right(*author) || self.profile_of(*author).is_none())
            })
            .max_by_key(|(author, _, change)| (change.epoch, Reverse(rank(*author))));
        if let Some((_, _, change)) = newest {
            return self.read_letter(change);
        }
        let rival = others()
            .filter(|(author, _, change)| {
                change.epoch > self.epoch || (change.epoch == self.epoch && !self.removed.contains(author))
            })
            .max_by_key(|(_, _, change)| change.epoch);
        match rival {
            Some((author, changed_at, change)) if captain == self.me() => {
                // Стать капитаном он мог, только если долго меня не слышал. Тогда и я долго не слышал его.
                let was_away = self.last_heard(author).is_none_or(|heard| changed_at.since(heard) >= SILENCE_SECS);
                let trusted = was_away && !self.removed.contains(&author);
                let removed = change.removed.iter().copied().filter(|player| trusted && *player != self.me()).collect();
                KeyNews::Rival { removed }
            }
            _ => KeyNews::Nothing,
        }
    }

    /// Ищет в новом коде ключ для меня. Исключён я, только если его нет ни в одной из частей.
    fn read_letter(&self, change: &KeyChange) -> KeyNews {
        let parts = || self.changes().map(|(.., part)| part).filter(|part| part.tag == change.tag);
        let secret = parts()
            .find_map(|part| part.key_for(self.me()))
            .and_then(|sealed| open_envelope(&self.me, &change.ephemeral, sealed));
        match secret {
            Some(secret) => KeyNews::Fresh { secret, epoch: change.epoch },
            None if parts().count() < usize::from(change.parts) => KeyNews::Nothing,
            None => KeyNews::LockedOut,
        }
    }

    /// Есть ли в этой записи о смене кода ключ для игрока.
    pub fn has_letter(&self, key: &CellKey, player: PlayerId) -> bool {
        matches!(self.cells.get(key).map(|cell| &cell.body), Some(Body::KeyChange(change)) if change.key_for(player).is_some())
    }

    /// Создаёт новый код и сразу переходит на него. Исключённые его не получат.
    pub fn change_code(&mut self, remove: &[PlayerId], now: Stamp) -> NewCode {
        let secret: [u8; 32] = random_bytes();
        let epoch = self.changes().map(|(_, _, change)| change.epoch).fold(self.epoch, u16::max) + 1;
        let removed: HashSet<PlayerId> = self.removed.iter().chain(remove).copied().filter(|id| *id != self.me()).collect();
        let envelope = Envelope::new();
        let mut keys: Vec<(PlayerId, SealedKey)> = self
            .cells
            .iter()
            .filter(|(key, _)| !removed.contains(&key.author))
            .filter_map(|(key, cell)| match &cell.body {
                Body::Profile(profile) => Some((key.author, envelope.seal(&profile.public_key, &secret)?)),
                _ => None,
            })
            .collect();
        keys.sort_unstable_by_key(|(player, _)| *player);
        let parts = keys.chunks(KeyChange::KEYS_PER_PART);
        let whole = KeyChange {
            public_key: self.my_public_key(),
            epoch,
            tag: SquadKeys::derive(&secret).tag(),
            ephemeral: envelope.public_key(),
            parts: parts.len() as u16,
            removed: removed.into_iter().collect(),
            keys: Vec::new(),
        };
        let records = parts
            .enumerate()
            .map(|(slot, keys)| {
                let part = KeyChange { keys: keys.to_vec(), ..whole.clone() };
                let plain = part.encode();
                self.publish(CellKind::KeyChange, slot as u16, Body::KeyChange(part), plain, now)
            })
            .collect();
        self.adopt_key(&secret, epoch);
        NewCode { secret, epoch, records }
    }

    pub(crate) fn removed_by_current_code(&self) -> HashSet<PlayerId> {
        self.changes()
            .filter(|(_, _, change)| self.is_current(change))
            .flat_map(|(_, _, change)| change.removed.iter().copied())
            .filter(|player| *player != self.me())
            .collect()
    }

    fn captain_among(&self, entries: &HashMap<PlayerId, Stamp>, now: Stamp) -> Option<PlayerId> {
        let members: Vec<Member> = self
            .cells
            .iter()
            .filter_map(|(key, cell)| match &cell.body {
                Body::Profile(profile) if !profile.left && !profile.server => Some(Member {
                    id: key.author,
                    joined: self.rank(entries, key.author).0,
                    last_heard: if key.author == self.me() { now } else { self.last_heard(key.author)? },
                }),
                _ => None,
            })
            .collect();
        elect(&members, now)
    }

    /// Вернувшийся после выхода называет новое время, поэтому берём более позднее из двух.
    fn rank(&self, entries: &HashMap<PlayerId, Stamp>, player: PlayerId) -> Rank {
        let entered = entries.get(&player).copied().unwrap_or(Stamp::MAX);
        (self.profile_of(player).map_or(Stamp::MAX, |profile| profile.joined.max(entered)), player)
    }

    /// Кто когда вошёл, со слов других. Поручитель не может поручиться раньше, чем вошёл сам.
    fn entries(&self) -> HashMap<PlayerId, Stamp> {
        let mut vouches: HashMap<PlayerId, Vec<(PlayerId, Stamp)>> = HashMap::new();
        for (CellKey { author, .. }, cell) in self.cells.iter().filter(|(_, cell)| cell.trusted) {
            if let Body::Vouch(vouch) = &cell.body {
                vouches.entry(*author).or_default().push((vouch.newcomer, cell.record.stamp));
            }
        }
        let mut entries = HashMap::new();
        let mut queue = BinaryHeap::from([Reverse((Stamp::default(), self.founder))]);
        while let Some(Reverse((entered, player))) = queue.pop() {
            if entries.contains_key(&player) {
                continue;
            }
            entries.insert(player, entered);
            for (newcomer, stamp) in vouches.get(&player).into_iter().flatten() {
                queue.push(Reverse((entered.max(*stamp), *newcomer)));
            }
        }
        entries
    }

    fn changes(&self) -> impl Iterator<Item = (PlayerId, Stamp, &KeyChange)> {
        self.cells.iter().filter_map(|(key, cell)| match &cell.body {
            Body::KeyChange(change) => Some((key.author, cell.record.stamp, change)),
            _ => None,
        })
    }

    fn is_current(&self, change: &KeyChange) -> bool {
        change.tag == self.keys().tag()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshmap_crypto::{Identity, Invite};
    use meshmap_proto::{Paint, Profile};

    use crate::Merge;

    fn at(secs: u32) -> Stamp {
        Stamp::from_secs(secs)
    }

    fn invite() -> Invite {
        Invite::first([7; 32], Identity::from_secret(&[1; 32]).public_key(), 0, 0, String::new())
    }

    /// Отряд, в котором все всё друг о друге знают. Первый его создал.
    fn squad<const N: usize>() -> [World; N] {
        let mut worlds: [World; N] =
            std::array::from_fn(|index| World::new(&invite(), Identity::from_secret(&[index as u8 + 1; 32])));
        for index in 0..N {
            let public_key = worlds[index].my_public_key();
            let profile = Profile { public_key, joined: at(index as u32), left: false, server: false, callsign: String::new(), paint: Paint::Ready(0) };
            let record = worlds[index].publish_profile(profile, at(100));
            spread(&mut worlds, &record);
        }
        for index in 1..N {
            let newcomer = worlds[index].me();
            let record = worlds[0].publish_vouch(newcomer, at(100 + index as u32));
            spread(&mut worlds, &record);
        }
        worlds
    }

    fn spread_all(worlds: &mut [World], records: &[Record]) {
        records.iter().for_each(|record| spread(worlds, record));
    }

    fn spread(worlds: &mut [World], record: &Record) {
        worlds.iter_mut().for_each(|world| {
            world.merge(record.clone(), at(100_000));
        });
    }

    fn follow(world: &mut World, now: Stamp) -> KeyNews {
        let news = world.key_news(now);
        if let KeyNews::Fresh { secret, epoch } = &news {
            world.adopt_key(secret, *epoch);
        }
        news
    }

    #[test]
    fn early_date_written_by_the_newcomer_does_not_count() {
        let mut worlds = squad::<3>();
        let public_key = worlds[2].my_public_key();
        let profile = Profile { public_key, joined: at(0), left: false, server: false, callsign: String::new(), paint: Paint::Ready(0) };
        let record = worlds[2].publish_profile(profile, at(200));
        spread(&mut worlds, &record);
        let gone = worlds[0].profile_of(worlds[0].me()).unwrap().clone();
        let record = worlds[0].publish_profile(Profile { left: true, ..gone }, at(200));
        spread(&mut worlds, &record);
        assert_eq!(worlds[1].captain(at(210)), Some(worlds[1].me()));
    }

    #[test]
    fn computer_never_leads_the_squad() {
        let mut worlds = squad::<3>();
        let computer = worlds[0].profile_of(worlds[0].me()).unwrap().clone();
        let record = worlds[0].publish_profile(Profile { server: true, ..computer }, at(200));
        spread(&mut worlds, &record);
        assert!(worlds.iter().all(|world| world.captain(at(210)) == Some(worlds[1].me())));
    }

    #[test]
    fn removed_player_is_left_with_the_old_code() {
        let mut worlds = squad::<3>();
        let removed = worlds[2].me();
        let code = worlds[0].change_code(&[removed], at(300));
        spread_all(&mut worlds, &code.records);
        assert!(matches!(follow(&mut worlds[1], at(301)), KeyNews::Fresh { epoch: 1, .. }));
        assert_eq!(follow(&mut worlds[2], at(301)), KeyNews::LockedOut);
        assert_eq!(worlds[1].players().len(), 2);
        assert_eq!(worlds[0].keys().tag(), worlds[1].keys().tag());

        // Записи после смены шифра у всех одинаковые, пересылать их незачем.
        let key = CellKey::single(worlds[0].me(), CellKind::Profile);
        assert_eq!(worlds[0].record(&key), worlds[1].record(&key));
    }

    #[test]
    fn ordinary_player_cannot_change_the_code() {
        let mut worlds = squad::<3>();
        let victim = worlds[0].me();
        let code = worlds[2].change_code(&[victim], at(300));
        spread_all(&mut worlds, &code.records);
        assert_eq!(follow(&mut worlds[1], at(301)), KeyNews::Nothing);
        // Капитан слышал его только что, поэтому исключениям не верит, но собирает всех на новый код.
        assert_eq!(worlds[0].key_news(at(301)), KeyNews::Rival { removed: vec![] });
    }

    #[test]
    fn two_captains_agree_when_they_meet() {
        let mut worlds = squad::<4>();
        let spy = worlds[3].me();
        let late = at(100 + SILENCE_SECS + 60);
        // Второй давно не слышал первого и сам исключил чужого.
        let code = worlds[1].change_code(&[spy], late);
        for record in code.records {
            worlds[2].merge(record.clone(), late);
            worlds[0].merge(record, late);
        }
        let KeyNews::Rival { removed } = worlds[0].key_news(late) else { panic!("капитан не заметил второго") };
        assert_eq!(removed, [spy]);
        let shared = worlds[0].change_code(&removed, late);
        spread_all(&mut worlds, &shared.records);
        for index in [1, 2] {
            assert!(matches!(follow(&mut worlds[index], late), KeyNews::Fresh { epoch: 2, .. }));
            assert_eq!(worlds[index].keys().tag(), worlds[0].keys().tag());
        }
        assert_eq!(follow(&mut worlds[3], late), KeyNews::LockedOut);
    }

    /// Отряд, в котором капитан знает ещё тысячу человек.
    fn crowded() -> ([World; 3], usize) {
        const CROWD: u32 = 1_000;
        let mut worlds = squad::<3>();
        for index in 0..CROWD {
            let mut secret = [9; 32];
            secret[..4].copy_from_slice(&index.to_be_bytes());
            let mut fighter = World::new(&invite(), Identity::from_secret(&secret));
            let public_key = fighter.my_public_key();
            let profile = Profile { public_key, joined: at(200), left: false, server: false, callsign: String::new(), paint: Paint::Ready(0) };
            let record = fighter.publish_profile(profile, at(200));
            assert_eq!(worlds[0].merge(record, at(300)), Merge::Accepted);
        }
        (worlds, CROWD as usize + 3)
    }

    #[test]
    fn code_reaches_everyone_in_a_big_squad() {
        let (mut worlds, size) = crowded();
        let removed = worlds[2].me();
        let NewCode { records, .. } = worlds[0].change_code(&[removed], at(300));
        assert_eq!(records.len(), (size - 1).div_ceil(KeyChange::KEYS_PER_PART));
        assert!(records.iter().all(|record| record.encoded_len() < 5_000), "часть должна помещаться в кадр");

        let friend = worlds[1].me();
        let (mine, others): (Vec<_>, Vec<_>) = records.into_iter().partition(|record| worlds[0].has_letter(&record.key, friend));
        assert_eq!(mine.len(), 1);
        // Чужие части ещё не повод считать себя исключённым.
        spread_all(&mut worlds, &others);
        assert_eq!(follow(&mut worlds[1], at(301)), KeyNews::Nothing);
        assert_eq!(follow(&mut worlds[2], at(301)), KeyNews::Nothing);
        spread_all(&mut worlds, &mine);
        assert!(matches!(follow(&mut worlds[1], at(301)), KeyNews::Fresh { epoch: 1, .. }));
        assert_eq!(follow(&mut worlds[2], at(301)), KeyNews::LockedOut);
        assert_eq!(worlds[1].keys().tag(), worlds[0].keys().tag());
    }

    #[test]
    fn parts_of_a_previous_code_do_not_get_in_the_way() {
        let (mut worlds, _) = crowded();
        let first = worlds[0].change_code(&[], at(300));
        spread_all(&mut worlds, &first.records);
        follow(&mut worlds[1], at(301));
        // Почти все вышли из списка, и новый код поместился в одну часть.
        let crowd: Vec<PlayerId> = worlds[0].players().iter().map(|player| player.id).filter(|id| *id != worlds[1].me()).collect();
        let second = worlds[0].change_code(&crowd, at(400));
        assert_eq!(second.records.len(), 1);
        spread_all(&mut worlds, &second.records);
        assert!(matches!(follow(&mut worlds[1], at(401)), KeyNews::Fresh { epoch: 2, .. }));
        assert_eq!(worlds[1].players().len(), 2);
    }
}
