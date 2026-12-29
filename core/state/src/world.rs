use std::collections::{HashMap, HashSet};

use meshmap_crypto::{player_id, verify, Identity, Invite, SquadKeys, SIGNATURE_LEN};
use meshmap_proto::{
    CellKey, CellKind, DecodeError, Extension, GeoPoint, KeyChange, Look, Marker, Pace, Paint, PictureId, PlayerId, Position,
    Profile, Record, ServerNote, Stamp, Status, VitalsId, Vouch, Writer,
};

use crate::picture::picture_id;
use crate::trail::{Trail, TrailPiece};

/// Часы телефонов немного расходятся. Записи дальше этого запаса в будущем отбрасываем.
const MAX_CLOCK_SKEW_SECS: u32 = 120;
/// Сколько помнить метку после конца её срока, чтобы опоздавшая копия её не воскресила.
const FORGET_MARKER_SECS: u32 = 3600;
/// Насколько позже срока новое место ещё продолжает прежний след.
const TRAIL_PATIENCE_SECS: u32 = 15;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Merge {
    Accepted,
    /// Такая же или более новая запись уже есть.
    Stale,
    /// Чужая, испорченная или из будущего.
    Rejected,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Body {
    Status(Status),
    Position(Position),
    Profile(Profile),
    Marker(Marker),
    Extension(Extension),
    Vouch(Vouch),
    KeyChange(KeyChange),
    /// Сам рисунок остаётся в записи, чтобы не держать его в памяти дважды.
    Picture(PictureId),
    Server(ServerNote),
    Look(Look),
    Pace(Pace),
}

pub(crate) struct Cell {
    pub record: Record,
    pub body: Body,
    /// Подпись проверена. Метка могла прийти раньше профиля, тогда ключа автора ещё нет.
    pub trusted: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct PlayerView {
    pub id: PlayerId,
    pub callsign: Option<String>,
    pub paint: Paint,
    /// Компьютер отряда, а не человек.
    pub server: bool,
    pub vitals: VitalsId,
    /// Как это состояние выглядит у самого игрока.
    pub look: Look,
    pub vitals_since: Option<Stamp>,
    pub position: Option<(Position, Stamp)>,
    pub last_heard: Stamp,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MarkerView {
    pub author: PlayerId,
    pub slot: u16,
    pub marker: Marker,
    pub expires: Stamp,
}

/// Последнее, что в отряде сказали о сервере.
#[derive(Debug, Clone, PartialEq)]
pub struct ServerView {
    pub note: ServerNote,
    pub author: PlayerId,
    pub at: Stamp,
}

/// Частота обмена и кто её задал.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PaceView {
    pub pace: Pace,
    pub author: PlayerId,
    pub at: Stamp,
}

/// Всё, что телефон знает об игре.
pub struct World {
    pub(crate) me: Identity,
    pub(crate) founder: PlayerId,
    /// Ключ сети, один на всю игру. Им закрыты только записи о смене кода.
    network: SquadKeys,
    /// Ключ нынешнего кода. Им закрыто всё остальное.
    keys: SquadKeys,
    /// Который это код по счёту.
    pub(crate) epoch: u16,
    pub(crate) removed: HashSet<PlayerId>,
    pub(crate) cells: HashMap<CellKey, Cell>,
    trails: HashMap<PlayerId, Trail>,
    /// Самая свежая запись о частоте. Она нужна при каждом новом месте, поэтому хранится готовой.
    pace: Option<PaceView>,
}

impl World {
    pub fn new(invite: &Invite, me: Identity) -> Self {
        Self {
            me,
            founder: player_id(&invite.founder),
            network: SquadKeys::derive(&invite.network),
            keys: SquadKeys::derive(&invite.secret),
            epoch: invite.epoch,
            removed: HashSet::new(),
            cells: HashMap::new(),
            trails: HashMap::new(),
            pace: None,
        }
    }

    pub fn me(&self) -> PlayerId {
        self.me.id()
    }

    pub fn my_public_key(&self) -> [u8; 32] {
        self.me.public_key()
    }

    pub fn keys(&self) -> &SquadKeys {
        &self.keys
    }

    pub fn network(&self) -> &SquadKeys {
        &self.network
    }

    // --- Записи

    pub fn publish_status(&mut self, status: Status, now: Stamp) -> Record {
        self.publish(CellKind::Status, 0, Body::Status(status), status.encode(), now)
    }

    pub fn publish_position(&mut self, position: Position, now: Stamp) -> Record {
        self.publish(CellKind::Position, 0, Body::Position(position), position.encode(), now)
    }

    pub fn publish_profile(&mut self, profile: Profile, now: Stamp) -> Record {
        let plain = profile.encode();
        self.publish(CellKind::Profile, 0, Body::Profile(profile), plain, now)
    }

    pub fn publish_marker(&mut self, slot: u16, marker: Marker, now: Stamp) -> Record {
        self.publish(CellKind::Marker, slot, Body::Marker(marker.clone()), marker.encode(), now)
    }

    pub fn publish_extension(&mut self, extension: Extension, now: Stamp) -> Record {
        let same_marker = |body: &Body| matches!(body, Body::Extension(e) if (e.owner, e.slot) == (extension.owner, extension.slot));
        let slot = self
            .own_cells(CellKind::Extension)
            .find(|(_, cell)| same_marker(&cell.body))
            .map(|(key, _)| key.slot)
            .unwrap_or_else(|| self.free_slot(CellKind::Extension));
        self.publish(CellKind::Extension, slot, Body::Extension(extension), extension.encode(), now)
    }

    pub fn publish_vouch(&mut self, newcomer: PlayerId, now: Stamp) -> Record {
        let vouch = Vouch { newcomer };
        self.publish(CellKind::Vouch, self.free_slot(CellKind::Vouch), Body::Vouch(vouch), vouch.encode(), now)
    }

    /// `None`: такой рисунок в игре уже есть.
    pub fn publish_picture(&mut self, image: Vec<u8>, now: Stamp) -> Option<Record> {
        let id = picture_id(&image);
        let slot = self.free_slot(CellKind::Picture);
        self.picture_key(id).is_none().then(|| self.publish(CellKind::Picture, slot, Body::Picture(id), image, now))
    }

    pub fn publish_server(&mut self, note: ServerNote, now: Stamp) -> Record {
        // Новость должна победить прежнюю, даже если часы её автора спешили.
        let now = self.server().map_or(now, |known| now.max(known.at.next()));
        let plain = note.encode();
        self.publish(CellKind::Server, 0, Body::Server(note), plain, now)
    }

    pub fn publish_pace(&mut self, pace: Pace, now: Stamp) -> Record {
        let now = self.pace.map_or(now, |known| now.max(known.at.next()));
        self.publish(CellKind::Pace, 0, Body::Pace(pace), pace.encode(), now)
    }

    pub fn publish_look(&mut self, vitals: VitalsId, look: Look, now: Stamp) -> Record {
        let plain = look.encode();
        self.publish(CellKind::Look, vitals.0, Body::Look(look), plain, now)
    }

    pub fn free_marker_slot(&self) -> u16 {
        self.free_slot(CellKind::Marker)
    }

    pub fn merge(&mut self, record: Record, now: Stamp) -> Merge {
        if record.stamp > now.plus(MAX_CLOCK_SKEW_SECS) {
            return Merge::Rejected;
        }
        if self.stamp_of(&record.key).is_some_and(|known| known >= record.stamp) {
            return Merge::Stale;
        }
        // Записи о смене кода ходят всегда: по ним отставший телефон узнаёт, что код сменился.
        if record.key.kind != CellKind::KeyChange && self.removed.contains(&record.key.author) {
            return Merge::Rejected;
        }
        let Some(mut plain) = self.keys_for(record.key.kind).open(&record) else { return Merge::Rejected };
        let signature = if is_signed(record.key.kind) {
            let Some(body_len) = plain.len().checked_sub(SIGNATURE_LEN) else { return Merge::Rejected };
            let signature = plain.split_off(body_len);
            Some(signature.try_into().expect("отрезано ровно столько"))
        } else {
            None
        };
        let Ok(body) = decode_body(record.key.kind, &plain) else { return Merge::Rejected };
        if is_forgotten(&body, now) {
            return Merge::Stale;
        }
        let trusted = match signature {
            None => true,
            Some(signature) => match self.check_signature(&record, &body, &plain, &signature) {
                Some(true) => true,
                Some(false) => return Merge::Rejected,
                None => false,
            },
        };
        self.store(Cell { record, body, trusted });
        Merge::Accepted
    }

    /// Удаляет давно истёкшие метки. Возвращает их ключи.
    pub fn sweep(&mut self, now: Stamp) -> Vec<CellKey> {
        let old: Vec<CellKey> =
            self.cells.iter().filter(|(_, cell)| is_forgotten(&cell.body, now)).map(|(key, _)| *key).collect();
        // Своя ячейка остаётся: по ней видно, какие номера уже заняты.
        let old: Vec<CellKey> = old.into_iter().filter(|key| key.author != self.me()).collect();
        for key in &old {
            self.cells.remove(key);
        }
        old
    }

    pub fn stamps(&self) -> impl Iterator<Item = (CellKey, Stamp)> + '_ {
        self.cells.values().map(|cell| (cell.record.key, cell.record.stamp))
    }

    pub fn stamp_of(&self, key: &CellKey) -> Option<Stamp> {
        self.cells.get(key).map(|cell| cell.record.stamp)
    }

    pub fn records(&self) -> impl Iterator<Item = &Record> {
        self.cells.values().map(|cell| &cell.record)
    }

    pub fn record(&self, key: &CellKey) -> Option<&Record> {
        self.cells.get(key).map(|cell| &cell.record)
    }

    // --- Что показать

    pub fn position_of(&self, player: PlayerId) -> Option<(Position, Stamp)> {
        let cell = self.cells.get(&CellKey::single(player, CellKind::Position))?;
        match &cell.body {
            Body::Position(position) => Some((*position, cell.record.stamp)),
            _ => None,
        }
    }

    pub fn status_of(&self, player: PlayerId) -> Option<Status> {
        match &self.cells.get(&CellKey::single(player, CellKind::Status))?.body {
            Body::Status(status) => Some(*status),
            _ => None,
        }
    }

    pub fn profile_of(&self, player: PlayerId) -> Option<&Profile> {
        match &self.cells.get(&CellKey::single(player, CellKind::Profile))?.body {
            Body::Profile(profile) => Some(profile),
            _ => None,
        }
    }

    /// Вид состояния, каким его назвал сам игрок. `None`: своё состояние, описание которого ещё не дошло.
    pub fn look_of(&self, player: PlayerId, vitals: VitalsId) -> Option<Look> {
        self.published_look(player, vitals).cloned().or_else(|| Look::standard(vitals))
    }

    /// Состояния, вид которых игрок уже рассказал отряду.
    pub fn published_looks(&self, player: PlayerId) -> Vec<VitalsId> {
        let looks = self.cells.keys().filter(|key| key.author == player && key.kind == CellKind::Look);
        looks.map(|key| VitalsId(key.slot)).collect()
    }

    /// Самая поздняя запись, которую игрок сделал сам. Каким путём она пришла, неважно.
    pub fn last_heard(&self, player: PlayerId) -> Option<Stamp> {
        [CellKind::Position, CellKind::Status, CellKind::Profile]
            .into_iter()
            .filter_map(|kind| self.stamp_of(&CellKey::single(player, kind)))
            .max()
    }

    pub fn distance_to(&self, player: PlayerId) -> Option<f64> {
        let (mine, _) = self.position_of(self.me())?;
        let (theirs, _) = self.position_of(player)?;
        Some(mine.point.distance_m(&theirs.point))
    }

    /// Все в отряде, включая меня. Вышедших здесь нет.
    pub fn players(&self) -> Vec<PlayerView> {
        let mut ids: Vec<PlayerId> =
            self.cells.keys().filter(|key| is_personal(key.kind)).map(|key| key.author).collect();
        ids.sort_unstable();
        ids.dedup();
        ids.into_iter().filter(|id| !self.profile_of(*id).is_some_and(|p| p.left)).map(|id| self.player(id)).collect()
    }

    pub fn markers(&self, now: Stamp) -> Vec<MarkerView> {
        let mut extensions: HashMap<(PlayerId, u16), Stamp> = HashMap::new();
        for cell in self.cells.values().filter(|cell| cell.trusted) {
            if let Body::Extension(extension) = &cell.body {
                let until = extensions.entry((extension.owner, extension.slot)).or_insert(extension.until);
                *until = extension.until.max(*until);
            }
        }
        let mut markers: Vec<MarkerView> = self
            .cells
            .iter()
            .filter(|(_, cell)| cell.trusted)
            .filter_map(|(key, cell)| match &cell.body {
                Body::Marker(marker) if !marker.removed => {
                    let extended = extensions.get(&(key.author, key.slot)).copied();
                    let expires = extended.map_or(marker.expires, |until| until.max(marker.expires));
                    Some(MarkerView { author: key.author, slot: key.slot, marker: marker.clone(), expires })
                }
                _ => None,
            })
            .filter(|view| view.expires > now)
            .collect();
        markers.sort_unstable_by_key(|view| (view.author, view.slot));
        markers
    }

    pub fn server(&self) -> Option<ServerView> {
        self.cells
            .iter()
            .filter(|(_, cell)| cell.trusted)
            .filter_map(|(key, cell)| match &cell.body {
                Body::Server(note) => Some((cell.record.stamp, key.author, note)),
                _ => None,
            })
            .max_by_key(|(at, author, _)| (*at, *author))
            .map(|(at, author, note)| ServerView { note: note.clone(), author, at })
    }

    /// Частота обмена отряда. Обычная, пока никто её не менял.
    pub fn pace(&self) -> Pace {
        self.pace.map_or_else(Pace::default, |view| view.pace)
    }

    /// `None`: частоту ещё никто не менял.
    pub fn pace_set(&self) -> Option<PaceView> {
        self.pace
    }

    pub fn has_picture(&self, id: PictureId) -> bool {
        self.picture_key(id).is_some()
    }

    pub fn picture(&self, id: PictureId) -> Option<Vec<u8>> {
        let record = &self.cells.get(self.picture_key(id)?)?.record;
        let mut image = self.keys.open(record)?;
        image.truncate(image.len().checked_sub(SIGNATURE_LEN)?);
        Some(image)
    }

    /// Мой очередной шаг. `true`, если мой след вырос.
    pub fn walk(&mut self, point: GeoPoint, now: Stamp, min_step: f64) -> bool {
        self.trails.entry(self.me()).or_default().walk(point, now, min_step)
    }

    pub fn trail_of(&self, player: PlayerId) -> Vec<TrailPiece> {
        self.trails.get(&player).map(Trail::pieces).unwrap_or_default()
    }

    // --- Внутреннее

    fn player(&self, id: PlayerId) -> PlayerView {
        let status = self.status_of(id);
        let profile = self.profile_of(id);
        // Описание своего состояния идёт сразу за самим состоянием. До тех пор боец показан живым.
        let known = status.and_then(|status| Some((status.vitals, self.look_of(id, status.vitals)?)));
        let (vitals, look) =
            known.or_else(|| Some((VitalsId::ALIVE, self.look_of(id, VitalsId::ALIVE)?))).expect("у «Жив» вид есть всегда");
        PlayerView {
            id,
            callsign: profile.map(|profile| profile.callsign.clone()),
            paint: profile.map_or(Paint::of(id), |profile| profile.paint),
            server: profile.is_some_and(|profile| profile.server),
            vitals,
            look,
            vitals_since: status.map(|status| status.since),
            position: self.position_of(id),
            last_heard: self.last_heard(id).unwrap_or_default(),
        }
    }

    fn published_look(&self, player: PlayerId, vitals: VitalsId) -> Option<&Look> {
        let cell = self.cells.get(&CellKey { author: player, kind: CellKind::Look, slot: vitals.0 })?;
        match &cell.body {
            Body::Look(look) if cell.trusted => Some(look),
            _ => None,
        }
    }

    pub(crate) fn publish(&mut self, kind: CellKind, slot: u16, body: Body, mut plain: Vec<u8>, now: Stamp) -> Record {
        let key = CellKey { author: self.me(), kind, slot };
        // Время записи одного вида никогда не повторяется, на этом держится шифрование.
        let stamp = self.stamp_of(&key).map_or(now, |last| now.max(last.next()));
        if is_signed(kind) {
            plain.extend_from_slice(&self.me.sign(&signed_message(key, stamp, &plain)));
        }
        let record = self.keys_for(kind).seal(key, stamp, &plain);
        self.store(Cell { record: record.clone(), body, trusted: true });
        record
    }

    fn store(&mut self, cell: Cell) {
        let (key, stamp) = (cell.record.key, cell.record.stamp);
        let max_gap = self.pace().fresh_secs() + TRAIL_PATIENCE_SECS;
        match &cell.body {
            // Мой след точнее и строится прямо по GPS, см. [World::walk].
            Body::Position(_) if key.author == self.me() => {}
            Body::Position(position) => self.trails.entry(key.author).or_default().push(position.point, stamp, max_gap),
            Body::Status(status) => self.trails.entry(key.author).or_default().status_changed(status.vitals, status.since),
            Body::Profile(profile) => self.trust_earlier_cells(key.author, profile.public_key),
            _ => {}
        }
        self.cells.insert(key, cell);
        match key.kind {
            CellKind::KeyChange => self.drop_removed(),
            // Подпись частоты могла ждать профиля автора.
            CellKind::Pace | CellKind::Profile if self.stamp_of(&CellKey::single(key.author, CellKind::Pace)).is_some() => {
                self.choose_pace();
            }
            _ => {}
        }
    }

    fn choose_pace(&mut self) {
        let trusted = self.cells.iter().filter(|(_, cell)| cell.trusted);
        self.pace = trusted
            .filter_map(|(key, cell)| match cell.body {
                Body::Pace(pace) => Some(PaceView { pace, author: key.author, at: cell.record.stamp }),
                _ => None,
            })
            .max_by_key(|view| (view.at, view.author));
    }

    /// Переходит на новый код. Записи остаются теми же, меняется только их шифр. Он у всех получается
    /// одинаковым, поэтому пересылать их заново не нужно.
    pub fn adopt_key(&mut self, secret: &[u8; 32], epoch: u16) {
        let fresh = SquadKeys::derive(secret);
        for (key, cell) in self.cells.iter_mut().filter(|(key, _)| key.kind != CellKind::KeyChange) {
            if let Some(plain) = self.keys.open(&cell.record) {
                cell.record = fresh.seal(*key, cell.record.stamp, &plain);
            }
        }
        self.keys = fresh;
        self.epoch = epoch;
        self.drop_removed();
    }

    /// Забывает всё, что пришло от исключённых.
    fn drop_removed(&mut self) {
        self.removed = self.removed_by_current_code();
        let removed = &self.removed;
        self.cells.retain(|key, _| key.kind == CellKind::KeyChange || !removed.contains(&key.author));
        self.trails.retain(|player, _| !removed.contains(player));
        self.choose_pace();
    }

    /// Профиль пришёл позже меток того же автора: теперь их подписи можно проверить.
    fn trust_earlier_cells(&mut self, author: PlayerId, public_key: [u8; 32]) {
        let keys = &self.keys;
        self.cells.retain(|key, cell| {
            if key.author != author || cell.trusted {
                return true;
            }
            cell.trusted = keys.open(&cell.record).is_some_and(|plain| {
                let Some(body_len) = plain.len().checked_sub(SIGNATURE_LEN) else { return false };
                let (body, signature) = plain.split_at(body_len);
                let message = signed_message(*key, cell.record.stamp, body);
                verify(author, &public_key, &message, signature.try_into().expect("отрезано ровно столько"))
            });
            cell.trusted
        });
    }

    fn keys_for(&self, kind: CellKind) -> &SquadKeys {
        if kind == CellKind::KeyChange { &self.network } else { &self.keys }
    }

    fn picture_key(&self, id: PictureId) -> Option<&CellKey> {
        self.cells.iter().find(|(_, cell)| cell.trusted && cell.body == Body::Picture(id)).map(|(key, _)| key)
    }

    /// `None`: профиля автора ещё нет, проверить нечем.
    fn check_signature(
        &self,
        record: &Record,
        body: &Body,
        plain: &[u8],
        signature: &[u8; SIGNATURE_LEN],
    ) -> Option<bool> {
        let author = record.key.author;
        let public_key = match body {
            Body::Profile(profile) => profile.public_key,
            Body::KeyChange(change) => change.public_key,
            _ => self.profile_of(author)?.public_key,
        };
        Some(verify(author, &public_key, &signed_message(record.key, record.stamp, plain), signature))
    }

    fn own_cells(&self, kind: CellKind) -> impl Iterator<Item = (&CellKey, &Cell)> {
        let me = self.me();
        self.cells.iter().filter(move |(key, _)| key.author == me && key.kind == kind)
    }

    fn free_slot(&self, kind: CellKind) -> u16 {
        self.own_cells(kind).map(|(key, _)| key.slot).max().map_or(0, |last| last.wrapping_add(1))
    }
}

fn is_signed(kind: CellKind) -> bool {
    !matches!(kind, CellKind::Status | CellKind::Position)
}

fn is_personal(kind: CellKind) -> bool {
    matches!(kind, CellKind::Profile | CellKind::Position | CellKind::Status)
}

fn is_forgotten(body: &Body, now: Stamp) -> bool {
    let ends = match body {
        // Продлить метку мог кто-то ещё, поэтому сама она живёт дольше на самый большой срок.
        Body::Marker(marker) => marker.expires.plus(FORGET_MARKER_SECS),
        Body::Extension(extension) => extension.until,
        _ => return false,
    };
    now.since(ends) > FORGET_MARKER_SECS
}

fn signed_message(key: CellKey, stamp: Stamp, body: &[u8]) -> Vec<u8> {
    let mut out = Writer::new();
    key.encode(stamp, &mut out);
    out.raw(body);
    out.finish()
}

fn decode_body(kind: CellKind, plain: &[u8]) -> Result<Body, DecodeError> {
    Ok(match kind {
        CellKind::Status => Body::Status(Status::decode(plain)?),
        CellKind::Position => Body::Position(Position::decode(plain)?),
        CellKind::Profile => Body::Profile(Profile::decode(plain)?),
        CellKind::Marker => Body::Marker(Marker::decode(plain)?),
        CellKind::Extension => Body::Extension(Extension::decode(plain)?),
        CellKind::Vouch => Body::Vouch(Vouch::decode(plain)?),
        CellKind::KeyChange => Body::KeyChange(KeyChange::decode(plain)?),
        CellKind::Picture => Body::Picture(picture_id(plain)),
        CellKind::Server => Body::Server(ServerNote::decode(plain)?),
        CellKind::Look => Body::Look(Look::decode(plain)?),
        CellKind::Pace => Body::Pace(Pace::decode(plain)?),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshmap_proto::{GeoPoint, MarkerKind, MarkerSign, ServerCard};

    const START: Stamp = Stamp::MAX;

    fn now() -> Stamp {
        Stamp::from_secs(START.secs() / 2)
    }

    fn world(seed: u8) -> World {
        let founder = Identity::from_secret(&[1; 32]).public_key();
        World::new(&Invite::first([7; 32], founder, 0, 0, String::new()), Identity::from_secret(&[seed; 32]))
    }

    fn profile(world: &World) -> Profile {
        Profile { public_key: world.my_public_key(), joined: now(), left: false, server: false, callsign: "Лис".into(), paint: Paint::Ready(0) }
    }

    fn marker() -> Marker {
        Marker {
            point: GeoPoint { lat: 60.0, lon: 30.0 },
            sign: MarkerSign::Common(MarkerKind::Danger),
            created: now(),
            expires: now().plus(300),
            removed: false,
        }
    }

    #[test]
    fn newer_record_replaces_older() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let old = theirs.publish_status(Status { vitals: VitalsId::ALIVE, since: now() }, now());
        let new = theirs.publish_status(Status { vitals: VitalsId::WOUNDED, since: now() }, now());
        assert!(new.stamp > old.stamp, "время одной ячейки не повторяется");
        assert_eq!(mine.merge(new, now()), Merge::Accepted);
        assert_eq!(mine.merge(old, now()), Merge::Stale);
        assert_eq!(mine.status_of(theirs.me()).unwrap().vitals, VitalsId::WOUNDED);
    }

    #[test]
    fn color_comes_from_the_profile_or_from_the_player_number() {
        let (mut mine, mut theirs) = (world(1), world(2));
        mine.merge(theirs.publish_status(Status { vitals: VitalsId::ALIVE, since: now() }, now()), now());
        assert_eq!(mine.players()[0].paint, Paint::of(theirs.me()));
        let profile = Profile { paint: Paint::Own([1, 2, 3]), ..profile(&theirs) };
        mine.merge(theirs.publish_profile(profile, now()), now());
        assert_eq!(mine.players()[0].paint, Paint::Own([1, 2, 3]));
    }

    #[test]
    fn own_state_shows_up_together_with_its_look() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let (rest, look) = (VitalsId(3), Look { title: "Отдых".into(), sign: 3, paint: Paint::Ready(6) });
        mine.merge(theirs.publish_profile(profile(&theirs), now()), now());
        mine.merge(theirs.publish_status(Status { vitals: rest, since: now() }, now()), now());
        assert_eq!(mine.players()[0].vitals, VitalsId::ALIVE, "вид ещё не дошёл");
        mine.merge(theirs.publish_look(rest, look.clone(), now()), now());
        assert_eq!((mine.players()[0].vitals, &mine.players()[0].look), (rest, &look));

        // Изменили название: время состояния прежнее, а вид новый.
        let renamed = Look { title: "Сон".into(), ..look };
        mine.merge(theirs.publish_look(rest, renamed.clone(), now()), now());
        assert_eq!((mine.players()[0].look.clone(), mine.players()[0].vitals_since), (renamed, Some(now())));
    }

    #[test]
    fn marker_waits_for_its_author() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let record = theirs.publish_marker(0, marker(), now());
        assert_eq!(mine.merge(record, now()), Merge::Accepted);
        assert!(mine.markers(now()).is_empty());
        let author = profile(&theirs);
        mine.merge(theirs.publish_profile(author, now()), now());
        assert_eq!(mine.markers(now()).len(), 1);
    }

    #[test]
    fn squad_member_cannot_forge_a_marker() {
        let (mut mine, mut theirs, forger) = (world(1), world(2), world(3));
        let author = profile(&theirs);
        mine.merge(theirs.publish_profile(author, now()), now());
        let key = CellKey { author: theirs.me(), kind: CellKind::Marker, slot: 0 };
        let mut plain = marker().encode();
        plain.extend_from_slice(&forger.me.sign(&signed_message(key, now(), &plain)));
        let forged = forger.keys.seal(key, now(), &plain);
        assert_eq!(mine.merge(forged, now()), Merge::Rejected);
    }

    #[test]
    fn anyone_can_prolong_a_marker() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let author = profile(&theirs);
        mine.merge(theirs.publish_profile(author, now()), now());
        mine.merge(theirs.publish_marker(0, marker(), now()), now());
        mine.publish_extension(Extension { owner: theirs.me(), slot: 0, until: now().plus(900) }, now());
        assert_eq!(mine.markers(now().plus(600)).len(), 1);
        assert!(mine.markers(now().plus(901)).is_empty());
    }

    #[test]
    fn latest_pace_wins_and_waits_for_its_author() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let slow = Pace { every_secs: 300, ..Pace::default() };
        assert_eq!((mine.pace(), mine.pace_set()), (Pace::default(), None));
        mine.merge(theirs.publish_pace(slow, now().plus(60)), now());
        assert_eq!(mine.pace(), Pace::default(), "подпись ещё нечем проверить");
        mine.merge(theirs.publish_profile(profile(&theirs), now()), now());
        assert_eq!(mine.pace(), slow);
        // Мои часы отстают, но я сказал позже.
        mine.publish_pace(Pace::default(), now());
        assert_eq!((mine.pace(), mine.pace_set().unwrap().author), (Pace::default(), mine.me()));
    }

    #[test]
    fn rare_messages_do_not_tear_the_trail() {
        for (every_secs, pieces) in [(30, 2), (300, 1)] {
            let (mut mine, mut theirs) = (world(1), world(2));
            mine.publish_pace(Pace { every_secs, ..Pace::default() }, now());
            for step in 0..4u32 {
                let point = GeoPoint { lat: 60.0, lon: 30.0 }.shifted(0.0, f64::from(step) * 100.0);
                let at = now().plus(if step < 2 { step } else { 300 + step });
                let position = Position { point, course: None, speed: 0.0, accuracy: 5.0 };
                mine.merge(theirs.publish_position(position, at), at);
            }
            assert_eq!(mine.trail_of(theirs.me()).len(), pieces, "раз в {every_secs} с");
        }
    }

    #[test]
    fn latest_word_about_the_server_wins() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let author = profile(&theirs);
        mine.merge(theirs.publish_profile(author, now()), now());
        let note = |name: &str, removed| ServerNote {
            card: ServerCard { key: [1; 32], name: name.into(), addresses: Vec::new() },
            removed,
        };
        mine.merge(theirs.publish_server(note("Штаб", false), now().plus(60)), now());
        assert_eq!(mine.server().unwrap().author, theirs.me());
        mine.publish_server(note("Штаб", true), now());
        assert!(mine.server().unwrap().note.removed);
    }

    #[test]
    fn records_from_the_future_are_rejected() {
        let (mut mine, mut theirs) = (world(1), world(2));
        let record = theirs.publish_status(Status { vitals: VitalsId::ALIVE, since: now() }, now().plus(3600));
        assert_eq!(mine.merge(record, now()), Merge::Rejected);
    }
}
