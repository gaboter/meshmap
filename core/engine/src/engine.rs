use std::path::Path;

use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use meshmap_crypto::{random_bytes, Code, Identity, Invite, InviteError};
use meshmap_mesh::{LinkId, LinkKind};
use meshmap_proto::{GeoPoint, MarkerSign, PictureId, PlayerId, ServerCard, VitalsId};
use meshmap_store::{GameId, Store, StoreError, StoredGame, TrackId};
use serde::Serialize;
use thiserror::Error;

use crate::api::{Action, Event, Fix, Now, Outcome, PaintType, Query, Refusal};
use crate::buttons::Buttons;
use crate::game::{Game, MAX_PICTURE_BYTES};
use crate::hex::parse_hex;
use crate::recorder::Recorder;
use crate::server::{show_card, ServerChoice};
use crate::snapshot::{Answer, CodeSnapshot, GameCard, Place, Snapshot, TrackCard, TrackPointSnapshot, TrackSnapshot};

const CALLSIGN: &str = "callsign";
const COLOR: &str = "color";
const BUTTONS: &str = "vitals_buttons";
const ACTIVE_GAME: &str = "active_game";
const RECORD_TRACK: &str = "record_track";
const WATCH_TRAILS: &str = "watch_trails";
const HIDE_MY_TRAIL: &str = "hide_my_trail";
/// Часы телефона поправляем по спутникам, только если они заметно врут.
const CLOCK_TOLERANCE_MS: i64 = 1_500;

#[derive(Debug, Error)]
pub enum EngineError {
    #[error(transparent)]
    Store(#[from] StoreError),
    #[error("испорченный пакет от Bluetooth")]
    BadPacket,
    #[error("испорченный рисунок метки")]
    BadPicture,
}

type Result<T> = std::result::Result<T, EngineError>;

/// На чём работает ядро.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    Phone,
    /// Компьютер отряда. Своего места у него нет, капитаном он не бывает, новости рассылает раз в [`Event::Tick`].
    Server,
}

pub struct Engine {
    role: Role,
    store: Store,
    callsign: Option<String>,
    color: Option<PaintType>,
    buttons: Buttons,
    game: Option<Game>,
    recorder: Recorder,
    /// Насколько часы телефона отстают от спутников.
    clock_offset_ms: i64,
}

impl Engine {
    pub fn open(path: &Path) -> Result<Self> {
        Self::with_store(Store::open(path)?, Role::Phone)
    }

    pub fn open_server(path: &Path) -> Result<Self> {
        Self::with_store(Store::open(path)?, Role::Server)
    }

    pub fn in_memory(role: Role) -> Result<Self> {
        Self::with_store(Store::in_memory()?, role)
    }

    fn with_store(store: Store, role: Role) -> Result<Self> {
        let callsign = store.setting(CALLSIGN)?;
        let color = store.setting(COLOR)?.and_then(|color| serde_json::from_str(&color).ok());
        let buttons = Buttons::load(store.setting(BUTTONS)?.as_deref());
        let recorder = Recorder::new(store.setting(RECORD_TRACK)?.is_some());
        Ok(Self { role, store, callsign, color, buttons, game: None, recorder, clock_offset_ms: 0 })
    }

    /// Продолжает игру, которая шла, когда приложение закрылось.
    pub fn restore(&mut self, now: Now) -> Result<Outcome> {
        let mut outcome = Outcome { changed: true, ..Outcome::default() };
        let active = self.store.setting(ACTIVE_GAME)?.and_then(|id| id.parse().ok()).map(GameId);
        let stored = self.store.games()?.into_iter().find(|game| Some(game.id) == active);
        if let Some(stored) = stored {
            self.enter(stored, self.corrected(now), &mut outcome)?;
        }
        Ok(outcome)
    }

    pub fn dispatch(&mut self, event: Event, now: Now) -> Result<Outcome> {
        if let Event::Fix(fix) = &event {
            self.adjust_clock(fix, now);
        }
        let now = self.corrected(now);
        let mut outcome = Outcome::default();
        match event {
            Event::SetCallsign { callsign } => self.set_callsign(callsign.trim(), now, &mut outcome)?,
            Event::SetColor { color } => self.set_color(color, now, &mut outcome)?,
            Event::PutButton { id, title, sign, paint } => {
                self.edit_buttons(|buttons| buttons.put(id.map(VitalsId), title.trim(), sign, paint), now, &mut outcome)?;
            }
            Event::RemoveButton { id } => {
                self.edit_buttons(|buttons| buttons.show(VitalsId(id), false), now, &mut outcome)?;
            }
            Event::RestoreButton { id } => {
                self.edit_buttons(|buttons| buttons.show(VitalsId(id), true), now, &mut outcome)?;
            }
            Event::CreateSquad { name, duration_secs } => self.create(name, duration_secs, now, &mut outcome)?,
            Event::JoinSquad { code } => self.join(&code, now, &mut outcome)?,
            Event::OpenSolo => self.open_solo(now, &mut outcome)?,
            Event::ResumeGame { game } => self.resume(GameId(game), now, &mut outcome)?,
            Event::DeleteGame { game } => self.delete(GameId(game), &mut outcome)?,
            Event::LeaveGame => self.leave(now, &mut outcome)?,
            Event::RecordTrack { on } => {
                self.set_flag(RECORD_TRACK, on)?;
                let game = self.game.as_ref().map(Game::id);
                self.recorder.set_enabled(on, &mut self.store, game);
                outcome.changed = true;
            }
            Event::DeleteTrack { track } => {
                // Трек, который пишется, удалить нельзя: следующей точке некуда было бы лечь.
                if self.recorder.current() != Some(TrackId(track)) {
                    self.store.delete_track(TrackId(track))?;
                    outcome.changed = true;
                }
            }
            Event::Tick => self.tick(now, &mut outcome)?,
            Event::ConnectServer { code } => self.connect_server(&code, now, &mut outcome),
            Event::AnnounceServer { code } => self.announce_server(&code, now, &mut outcome),
            event => {
                if let Event::WatchTrails { on } = &event {
                    self.set_flag(WATCH_TRAILS, *on)?;
                }
                if let Event::WatchMyTrail { on } = &event {
                    self.set_flag(HIDE_MY_TRAIL, !*on)?;
                }
                if let Some(game) = self.game.as_mut().filter(|game| !game.is_leaving()) {
                    if let Event::Fix(fix) = &event {
                        outcome.changed |= self.recorder.fix(fix, game.vitals(), game.id(), &self.store, now);
                    }
                    play(game, event, &self.buttons, now, &mut outcome)?;
                }
            }
        }
        Ok(outcome)
    }

    pub fn snapshot(&self, now: Now) -> Result<Snapshot> {
        let now = self.corrected(now);
        let game = self.game.as_ref().filter(|game| !game.is_leaving());
        let unix_secs = now.unix_ms / 1000;
        let games = self
            .store
            .games()?
            .into_iter()
            .filter(|stored| !stored.solo)
            .filter_map(|stored| Some((Invite::decode(&stored.invite).ok()?, stored)))
            .map(|(invite, stored)| GameCard {
                id: stored.id.0,
                opened_at: stored.opened_at * 1000,
                ends_at: invite.ends_at() * 1000,
                can_resume: unix_secs < invite.ends_at(),
                name: invite.name,
            })
            .collect();
        let current = self.recorder.current();
        let tracks = self.store.tracks()?.into_iter().filter(|track| Some(track.id) != current).map(|track| TrackCard {
            id: track.id.0,
            game: track.game.map(|game| game.0),
            started_at: track.started_at,
            ended_at: track.ended_at,
            meters: track.meters,
        });
        Ok(Snapshot {
            callsign: self.callsign.clone(),
            buttons: self.buttons.shown(),
            removed_buttons: self.buttons.restorable(),
            game: game.map(|game| game.snapshot(now)),
            games,
            recording: self.recorder.snapshot(),
            tracks: tracks.collect(),
        })
    }

    pub fn answer(&self, query: Query, now: Now) -> Result<Answer> {
        let game = self.game.as_ref();
        Ok(match query {
            Query::Track { track } => {
                let points = self.store.track_points(TrackId(track))?.into_iter().map(|point| TrackPointSnapshot {
                    at: point.at,
                    place: Place { lat: point.point.lat, lon: point.point.lon },
                    vitals: point.vitals.0,
                });
                Answer::Track(TrackSnapshot { looks: self.buttons.all(), points: points.collect() })
            }
            Query::Picture { picture } => {
                let image = parse_hex(&picture).and_then(|id| game?.picture(PictureId(id)));
                Answer::Picture(image.map(|image| STANDARD.encode(image)))
            }
            Query::ReadCode { code } => Answer::Code(Code::decode(&code).ok().map(|code| self.show_code(code, now))),
            Query::Links => Answer::Links(game.map(|game| game.links(self.corrected(now))).unwrap_or_default()),
        })
    }

    // --- Вход и выход

    fn set_callsign(&mut self, callsign: &str, now: Now, outcome: &mut Outcome) -> Result<()> {
        if callsign.is_empty() {
            return Ok(());
        }
        self.store.set_setting(CALLSIGN, Some(callsign))?;
        self.callsign = Some(callsign.to_owned());
        self.introduce(now, outcome);
        Ok(())
    }

    fn set_color(&mut self, color: PaintType, now: Now, outcome: &mut Outcome) -> Result<()> {
        if self.color != Some(color) {
            self.store.set_setting(COLOR, Some(&json(&color)))?;
            self.color = Some(color);
            self.introduce(now, outcome);
        }
        Ok(())
    }

    fn edit_buttons(&mut self, edit: impl FnOnce(&mut Buttons), now: Now, outcome: &mut Outcome) -> Result<()> {
        edit(&mut self.buttons);
        self.store.set_setting(BUTTONS, Some(&json(&self.buttons)))?;
        if let Some(game) = &mut self.game {
            game.follow_buttons(&self.buttons, now);
            game.pump(now, outcome);
        }
        outcome.changed = true;
        Ok(())
    }

    /// Рассказывает отряду мои новые позывной и цвет.
    fn introduce(&mut self, now: Now, outcome: &mut Outcome) {
        if let Some(game) = &mut self.game {
            game.rename(self.callsign.as_deref().unwrap_or_default(), self.color, now);
            game.pump(now, outcome);
        }
        outcome.changed = true;
    }

    fn create(&mut self, name: String, duration_secs: u32, now: Now, outcome: &mut Outcome) -> Result<()> {
        let identity: [u8; 32] = random_bytes();
        let founder = Identity::from_secret(&identity).public_key();
        let invite = Invite::first(random_bytes(), founder, unix_secs(now), duration_secs, name);
        self.add_and_enter(&invite, identity, false, now, outcome)
    }

    fn open_solo(&mut self, now: Now, outcome: &mut Outcome) -> Result<()> {
        if let Some(stored) = self.store.games()?.into_iter().find(|game| game.solo) {
            return self.enter(stored, now, outcome);
        }
        let identity: [u8; 32] = random_bytes();
        let founder = Identity::from_secret(&identity).public_key();
        let invite = Invite::first(random_bytes(), founder, unix_secs(now), u32::MAX, String::new());
        self.add_and_enter(&invite, identity, true, now, outcome)
    }

    fn join(&mut self, code: &str, now: Now, outcome: &mut Outcome) -> Result<()> {
        let (invite, server) = match read_squad(code) {
            Ok(code) => code,
            Err(error) => {
                outcome.refusal = Some(refuse(error));
                return Ok(());
            }
        };
        if u64::from(unix_secs(now)) >= invite.ends_at() {
            outcome.refusal = Some(Refusal::GameEnded);
            return Ok(());
        }
        match self.known_game(&invite, now, outcome)? {
            Some(id) => self.resume(id, now, outcome)?,
            None => self.add_and_enter(&invite, random_bytes(), false, now, outcome)?,
        }
        if let (Some(game), Some(server)) = (&mut self.game, server) {
            game.connect_server(server, false, now);
        }
        Ok(())
    }

    // --- Сервер отряда

    fn connect_server(&mut self, code: &str, now: Now, outcome: &mut Outcome) {
        let Some(game) = self.game.as_mut().filter(|game| !game.is_leaving() && !game.is_solo()) else { return };
        outcome.refusal = match Code::decode(code) {
            Err(error) => Some(refuse(error)),
            Ok(Code { server: None, .. }) => Some(Refusal::NotAServer),
            Ok(Code { invite: Some(invite), .. }) if !game.is_same_game(&invite) => Some(Refusal::OtherSquad),
            Ok(Code { server: Some(server), .. }) => {
                game.connect_server(server, true, now);
                game.pump(now, outcome);
                outcome.changed = true;
                None
            }
        };
    }

    fn announce_server(&mut self, code: &str, now: Now, outcome: &mut Outcome) {
        if let (Some(game), Ok(Code { server: Some(server), .. })) = (&mut self.game, Code::decode(code)) {
            game.announce_server(server, now);
            outcome.changed = true;
        }
    }

    fn show_code(&self, code: Code, now: Now) -> CodeSnapshot {
        let (game, invite) = (self.game.as_ref(), code.invite.as_ref());
        CodeSnapshot {
            this_squad: invite.is_some_and(|invite| game.is_some_and(|game| game.is_same_game(invite))),
            ended: invite.is_some_and(|invite| u64::from(unix_secs(self.corrected(now))) >= invite.ends_at()),
            server: code.server.as_ref().map(show_card),
            squad: code.invite.map(|invite| invite.name),
        }
    }

    /// Находит игру, в которой этот телефон уже был. Если код с тех пор сменился, запоминает новый.
    fn known_game(&mut self, invite: &Invite, now: Now, outcome: &mut Outcome) -> Result<Option<GameId>> {
        let games = self.store.games()?;
        let same_game = games.into_iter().filter_map(|stored| Some((Invite::decode(&stored.invite).ok()?, stored)));
        let Some((known, stored)) = same_game.filter(|(known, _)| known.is_same_game(invite)).max_by_key(|(known, _)| known.epoch)
        else {
            return Ok(None);
        };
        if known.epoch >= invite.epoch {
            return Ok(Some(stored.id));
        }
        // Исключённому прежнее имя уже не поможет: он входит как новый игрок.
        let was_locked_out = match self.game.as_ref().filter(|game| game.id() == stored.id) {
            Some(game) => game.is_locked_out(now),
            None => Game::open(&stored, known, self.role, "", None, &self.store, now)?.is_locked_out(now),
        };
        if was_locked_out {
            return Ok(None);
        }
        self.close(outcome)?;
        self.store.change_code(stored.id, &invite.encode(), &[])?;
        Ok(Some(stored.id))
    }

    fn set_flag(&self, name: &str, on: bool) -> Result<()> {
        Ok(self.store.set_setting(name, on.then_some("1"))?)
    }

    fn resume(&mut self, id: GameId, now: Now, outcome: &mut Outcome) -> Result<()> {
        if self.game.as_ref().is_some_and(|game| game.id() == id && !game.is_leaving()) {
            return Ok(());
        }
        let Some(mut stored) = self.store.games()?.into_iter().find(|game| game.id == id) else { return Ok(()) };
        // Вернувшийся встаёт в конец очереди на капитана.
        if let Ok(invite) = Invite::decode(&stored.invite) {
            stored.joined = unix_secs(now).saturating_sub(invite.starts_at);
        }
        self.enter(stored, now, outcome)
    }

    fn add_and_enter(
        &mut self,
        invite: &Invite,
        identity: [u8; 32],
        solo: bool,
        now: Now,
        outcome: &mut Outcome,
    ) -> Result<()> {
        let founder = Identity::from_secret(&identity).public_key() == invite.founder;
        // Часы новичка могут отставать, но раньше создателя отряда он войти не мог.
        let joined = unix_secs(now).saturating_sub(invite.starts_at).max(u32::from(!founder));
        let (code, opened_at) = (invite.encode(), u64::from(unix_secs(now)));
        let id = self.store.add_game(&code, &identity, joined, opened_at, solo)?;
        self.enter(StoredGame { id, invite: code, identity, joined, opened_at, solo }, now, outcome)
    }

    fn enter(&mut self, stored: StoredGame, now: Now, outcome: &mut Outcome) -> Result<()> {
        self.close(outcome)?;
        let Ok(invite) = Invite::decode(&stored.invite) else { return Ok(()) };
        let callsign = self.callsign.as_deref().unwrap_or_default();
        let mut game = Game::open(&stored, invite, self.role, callsign, self.color, &self.store, now)?;
        game.follow_buttons(&self.buttons, now);
        game.watch_all_trails(self.store.setting(WATCH_TRAILS)?.is_some());
        game.watch_my_trail(self.store.setting(HIDE_MY_TRAIL)?.is_none());
        if game.ended(now) {
            outcome.refusal = Some(Refusal::GameEnded);
            return Ok(());
        }
        self.store.touch_game(stored.id, stored.joined, u64::from(unix_secs(now)))?;
        self.store.set_setting(ACTIVE_GAME, Some(&stored.id.0.to_string()))?;
        outcome.actions.extend(game.radio());
        self.game = Some(game);
        Ok(())
    }

    fn leave(&mut self, now: Now, outcome: &mut Outcome) -> Result<()> {
        self.store.set_setting(ACTIVE_GAME, None)?;
        outcome.changed = true;
        match &mut self.game {
            Some(game) if !game.is_solo() => {
                game.say_goodbye(now);
                game.pump(now, outcome);
                Ok(())
            }
            _ => self.close(outcome),
        }
    }

    fn delete(&mut self, id: GameId, outcome: &mut Outcome) -> Result<()> {
        if self.game.as_ref().is_some_and(|game| game.id() == id) {
            self.store.set_setting(ACTIVE_GAME, None)?;
            self.close(outcome)?;
        }
        self.store.delete_game(id)?;
        ServerChoice::forget(&self.store, id)?;
        outcome.changed = true;
        Ok(())
    }

    fn close(&mut self, outcome: &mut Outcome) -> Result<()> {
        if let Some(mut game) = self.game.take() {
            game.save(&mut self.store)?;
            self.recorder.stop(&mut self.store, Some(game.id()));
            if !game.is_solo() {
                outcome.actions.push(Action::StopRadio);
            }
        }
        outcome.changed = true;
        Ok(())
    }

    fn tick(&mut self, now: Now, outcome: &mut Outcome) -> Result<()> {
        let Some(game) = &mut self.game else { return Ok(()) };
        outcome.changed |= self.recorder.tick(&mut self.store, game.id(), now);
        game.tick(&mut self.store, now, outcome)?;
        if game.ended(now) {
            self.store.set_setting(ACTIVE_GAME, None)?;
            self.close(outcome)?;
        } else if game.farewell_is_over(now) {
            self.close(outcome)?;
        }
        Ok(())
    }

    // --- Время

    fn adjust_clock(&mut self, fix: &Fix, now: Now) {
        if let Some(gps_ms) = fix.gps_time_ms {
            let offset = gps_ms as i64 - now.unix_ms as i64;
            if (offset - self.clock_offset_ms).abs() > CLOCK_TOLERANCE_MS {
                self.clock_offset_ms = if offset.abs() > CLOCK_TOLERANCE_MS { offset } else { 0 };
            }
        }
    }

    fn corrected(&self, now: Now) -> Now {
        Now { unix_ms: now.unix_ms.saturating_add_signed(self.clock_offset_ms), ..now }
    }
}

/// События, которые касаются только открытой игры.
fn play(game: &mut Game, event: Event, buttons: &Buttons, now: Now, outcome: &mut Outcome) -> Result<()> {
    match event {
        Event::PeerSeen { peer, rssi } => game.peer_seen(PlayerId(peer), rssi, now),
        Event::ConnectFailed { peer } => game.connect_failed(PlayerId(peer), now),
        Event::LinkUp { link, outgoing, mtu, server } => {
            let kind = if server { LinkKind::Server } else { LinkKind::Bluetooth { outgoing } };
            game.link_up(LinkId(link), kind, mtu, now, outcome);
        }
        Event::LinkDown { link } => game.link_down(LinkId(link), now, outcome),
        Event::LinkRssi { link, rssi } => game.link_rssi(LinkId(link), rssi),
        Event::Packet { link, data } => {
            let packet = STANDARD.decode(data).map_err(|_| EngineError::BadPacket)?;
            game.packet(LinkId(link), &packet, now, outcome);
        }
        Event::Fix(fix) => game.fix(fix, now, outcome),
        command => {
            match command {
                // То же состояние началось раньше, время не сбрасываем.
                Event::SetVitals { vitals } if VitalsId(vitals) == game.vitals() => {}
                Event::SetVitals { vitals } => game.set_vitals(VitalsId(vitals), buttons, now),
                Event::PlaceMarker { lat, lon, kind, lifetime_secs } => {
                    game.place_marker(GeoPoint { lat, lon }, MarkerSign::Common(kind.into()), lifetime_secs, now);
                }
                Event::PlaceOwnMarker { lat, lon, title, image, lifetime_secs } => {
                    let image = STANDARD.decode(image).map_err(|_| EngineError::BadPicture)?;
                    if image.len() > MAX_PICTURE_BYTES {
                        outcome.refusal = Some(Refusal::PictureTooBig);
                        return Ok(());
                    }
                    let sign = MarkerSign::Own { picture: game.share_picture(image, now), title };
                    game.place_marker(GeoPoint { lat, lon }, sign, lifetime_secs, now);
                }
                Event::RemoveMarker { slot } => game.remove_marker(slot, now),
                Event::ProlongMarker { author, slot, by_secs } => {
                    game.prolong_marker(PlayerId(author), slot, by_secs, now);
                }
                Event::WatchTrail { player, on } => game.watch_trail(PlayerId(player), on),
                Event::WatchTrails { on } => game.watch_all_trails(on),
                Event::WatchMyTrail { on } => game.watch_my_trail(on),
                Event::ShareMap { path, name, place, opacity } => {
                    outcome.refusal = game.share_map(Path::new(&path), &name, place, opacity, now).err();
                }
                Event::AcceptMap { map, into } => {
                    if let Some(map) = parse_hex(&map) {
                        game.accept_map(&map, Path::new(&into), now);
                    }
                }
                Event::DeclineMap { map } => {
                    if let Some(map) = parse_hex(&map) {
                        game.decline_map(&map);
                    }
                }
                Event::ShareServer { on } => game.share_server(on, now),
                Event::DisconnectServer => game.disconnect_server(),
                Event::SetPace { pace } => game.set_pace(pace.into(), now),
                Event::ChangeCode { remove } if game.is_captain(now) => {
                    let remove: Vec<PlayerId> = remove.map(PlayerId).into_iter().collect();
                    game.change_code(&remove, now, outcome);
                }
                _ => return Ok(()),
            }
            game.pump(now, outcome);
            outcome.changed = true;
        }
    }
    Ok(())
}

fn read_squad(code: &str) -> std::result::Result<(Invite, Option<ServerCard>), InviteError> {
    let Code { invite, server } = Code::decode(code)?;
    Ok((invite.ok_or(InviteError::NotAnInvite)?, server))
}

fn refuse(error: InviteError) -> Refusal {
    match error {
        InviteError::NotAnInvite => Refusal::NotAnInvite,
        InviteError::NewerVersion => Refusal::NewerVersion,
    }
}

fn json(value: &impl Serialize) -> String {
    serde_json::to_string(value).expect("строки и числа всегда становятся JSON")
}

fn unix_secs(now: Now) -> u32 {
    u32::try_from(now.unix_ms / 1000).unwrap_or(u32::MAX)
}
