use std::collections::{HashMap, HashSet};
use std::path::Path;

use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use meshmap_crypto::{Code, Identity, Invite, MapHash};
use meshmap_mesh::{LinkId, LinkKind, LinkQuality, Mesh, Output};
use meshmap_proto::{
    CellKind, Extension, GeoPoint, Marker, MarkerSign, Pace, Paint, PictureId, PlayerId, Position, Profile, Record,
    ServerCard, ServerNote, Stamp, Status, VitalsId,
};
use meshmap_share::{MapOffer, Moment, Neighbour, ShareError, Sharing, Stage};
use meshmap_state::{picture_id, KeyNews, MarkerView, Merge, NewCode, PlayerView, TrailPiece, World};
use meshmap_store::{GameId, Store, StoreError, StoredGame};

use crate::api::{Action, Fix, MapPlace, Now, Outcome, PaintType, Refusal};
use crate::buttons::Buttons;
use crate::engine::Role;
use crate::hex::hex;
use crate::server::{show_card, CurrentServer, ServerChoice};
use crate::snapshot::{
    GameSnapshot, LinkSnapshot, LinkState, LinksSnapshot, MarkerSnapshot, OfferSnapshot, OfferState, PaceSnapshot, Place, PlayerSnapshot,
    ServerSnapshot, TrailSnapshot, VitalsSnapshot,
};
use crate::tracker::Tracker;

/// Около 3 км/ч.
const WALKING_SPEED: f64 = 0.83;
const WALKING_STEP_M: f64 = 2.0;
const STANDING_STEP_M: f64 = 5.0;
/// После выхода радио работает ещё немного, чтобы новость успела уйти соседям.
const FAREWELL_MS: u64 = 2_000;
const SWEEP_EVERY_SECS: u32 = 60;
/// Рисунок метки идёт по сети одной записью и не должен занимать канал надолго.
pub(crate) const MAX_PICTURE_BYTES: usize = 12 * 1024;

/// Открытая игра.
pub(crate) struct Game {
    id: GameId,
    invite: Invite,
    role: Role,
    solo: bool,
    world: World,
    mesh: Mesh,
    sharing: Sharing,
    tracker: Tracker,
    watched: HashSet<PlayerId>,
    watch_all: bool,
    watch_me: bool,
    server: ServerChoice,
    server_unsaved: bool,
    /// Код сменился, на диске ещё прежний.
    code_unsaved: bool,
    /// Принято, но ещё не записано на диск.
    unsaved: Vec<Record>,
    last_sweep: Stamp,
    farewell_until: Option<u64>,
    routes: HashMap<PlayerId, Routes>,
}

/// Когда написана самая свежая новость о человеке, дошедшая каждым из путей.
#[derive(Clone, Copy, Default)]
struct Routes {
    bluetooth: Option<Stamp>,
    server: Option<Stamp>,
}

impl Game {
    pub fn open(
        stored: &StoredGame,
        invite: Invite,
        role: Role,
        callsign: &str,
        color: Option<PaintType>,
        store: &Store,
        now: Now,
    ) -> Result<Self, StoreError> {
        let identity = Identity::from_secret(&stored.identity);
        let mut game = Self {
            id: stored.id,
            solo: stored.solo,
            world: World::new(&invite, identity),
            invite,
            role,
            mesh: Mesh::default(),
            sharing: Sharing::new(Identity::from_secret(&stored.identity)),
            tracker: Tracker::default(),
            watched: HashSet::new(),
            watch_all: false,
            watch_me: false,
            server: ServerChoice::load(store, stored.id)?,
            server_unsaved: false,
            code_unsaved: false,
            unsaved: Vec::new(),
            last_sweep: Stamp::default(),
            farewell_until: None,
            routes: HashMap::new(),
        };
        let stamp = game.stamp(now);
        for record in store.cells(stored.id)? {
            game.world.merge(record, stamp);
        }
        if game.world.status_of(game.world.me()).is_none() {
            game.publish(|world| world.publish_status(Status { vitals: VitalsId::ALIVE, since: stamp }, stamp));
        }
        game.introduce(callsign, game.paint(color), Stamp::from_secs(stored.joined), false, now);
        Ok(game)
    }

    pub fn id(&self) -> GameId {
        self.id
    }

    pub fn is_same_game(&self, invite: &Invite) -> bool {
        self.invite.is_same_game(invite)
    }

    pub fn is_solo(&self) -> bool {
        self.solo
    }

    pub fn ended(&self, now: Now) -> bool {
        !self.solo && now.unix_ms / 1000 >= self.invite.ends_at()
    }

    pub fn is_leaving(&self) -> bool {
        self.farewell_until.is_some()
    }

    pub fn farewell_is_over(&self, now: Now) -> bool {
        self.farewell_until.is_some_and(|until| now.steady_ms >= until || self.mesh.neighbours().next().is_none())
    }

    pub fn radio(&self) -> Option<Action> {
        (!self.solo).then(|| Action::StartRadio {
            service: uuid_text(self.world.network().service_uuid()),
            me: self.world.me().0,
        })
    }

    pub fn vitals(&self) -> VitalsId {
        self.world.status_of(self.world.me()).map_or(VitalsId::ALIVE, |status| status.vitals)
    }

    // --- Команды игрока

    pub fn rename(&mut self, callsign: &str, color: Option<PaintType>, now: Now) {
        let joined = self.world.profile_of(self.world.me()).map_or(self.stamp(now), |profile| profile.joined);
        self.introduce(callsign, self.paint(color), joined, false, now);
    }

    pub fn say_goodbye(&mut self, now: Now) {
        let me = self.world.me();
        if let Some(profile) = self.world.profile_of(me).cloned() {
            self.introduce(&profile.callsign, profile.paint, profile.joined, true, now);
        }
        self.farewell_until = Some(now.steady_ms + FAREWELL_MS);
    }

    pub fn set_vitals(&mut self, vitals: VitalsId, buttons: &Buttons, now: Now) {
        self.tell_look(vitals, buttons, now);
        let stamp = self.stamp(now);
        self.publish(|world| world.publish_status(Status { vitals, since: stamp }, stamp));
    }

    /// Кнопки могли измениться. Чужие телефоны знают вид только тех состояний, в которых я уже был.
    pub fn follow_buttons(&mut self, buttons: &Buttons, now: Now) {
        if self.vitals() != VitalsId::ALIVE && !buttons.has(self.vitals()) {
            self.set_vitals(VitalsId::ALIVE, buttons, now);
        }
        let known = self.world.published_looks(self.world.me());
        for vitals in known.into_iter().chain([self.vitals()]) {
            self.tell_look(vitals, buttons, now);
        }
    }

    /// Вид состояния уходит в сеть, только если отряд знает его другим.
    fn tell_look(&mut self, vitals: VitalsId, buttons: &Buttons, now: Now) {
        let look = buttons.look(vitals).filter(|look| self.world.look_of(self.world.me(), vitals).as_ref() != Some(look));
        if let Some(look) = look {
            let stamp = self.stamp(now);
            self.publish(|world| world.publish_look(vitals, look, stamp));
        }
    }

    pub fn place_marker(&mut self, point: GeoPoint, sign: MarkerSign, lifetime_secs: u32, now: Now) {
        let stamp = self.stamp(now);
        let marker = Marker { point, sign, created: stamp, expires: stamp.plus(lifetime_secs), removed: false };
        self.publish(|world| world.publish_marker(world.free_marker_slot(), marker, stamp));
    }

    /// Рисунок уходит в сеть один раз, сколько бы меток с ним ни поставили.
    pub fn share_picture(&mut self, image: Vec<u8>, now: Now) -> PictureId {
        let id = picture_id(&image);
        let stamp = self.stamp(now);
        self.unsaved.extend(self.world.publish_picture(image, stamp));
        id
    }

    pub fn picture(&self, id: PictureId) -> Option<Vec<u8>> {
        self.world.picture(id)
    }

    pub fn remove_marker(&mut self, slot: u16, now: Now) {
        let stamp = self.stamp(now);
        if let Some(view) = self.find_marker(self.world.me(), slot, stamp) {
            self.publish(|world| world.publish_marker(slot, Marker { removed: true, ..view.marker }, stamp));
        }
    }

    pub fn prolong_marker(&mut self, author: PlayerId, slot: u16, by_secs: u32, now: Now) {
        let stamp = self.stamp(now);
        if let Some(view) = self.find_marker(author, slot, stamp) {
            let extension = Extension { owner: author, slot, until: view.expires.plus(by_secs) };
            self.publish(|world| world.publish_extension(extension, stamp));
        }
    }

    pub fn watch_all_trails(&mut self, on: bool) {
        self.watch_all = on;
        self.watched.clear();
    }

    pub fn watch_my_trail(&mut self, on: bool) {
        self.watch_me = on;
    }

    pub fn watch_trail(&mut self, player: PlayerId, on: bool) {
        if player == self.world.me() {
            return self.watch_my_trail(on);
        }
        if self.watch_all && !on {
            // Выключили одного: у остальных следы остаются.
            self.watch_all = false;
            self.watched = self.world.players().into_iter().map(|player| player.id).collect();
        }
        if on {
            self.watched.insert(player);
        } else {
            self.watched.remove(&player);
        }
    }

    // --- Карты отряду

    pub fn share_map(
        &mut self,
        path: &Path,
        name: &str,
        place: Option<MapPlace>,
        opacity: f64,
        now: Now,
    ) -> Result<(), Refusal> {
        if self.solo {
            return Ok(());
        }
        let moment = self.moment(now);
        self.sharing.share(path, name, place.map(Into::into), opacity, moment).map_err(|error| match error {
            ShareError::TooBig => Refusal::MapTooBig,
            ShareError::Unreadable => Refusal::MapUnreadable,
        })
    }

    pub fn accept_map(&mut self, map: &MapHash, into: &Path, now: Now) {
        let moment = self.moment(now);
        self.sharing.accept(map, into, moment);
    }

    pub fn decline_map(&mut self, map: &MapHash) {
        self.sharing.decline(map);
    }

    /// Карты идут только по Bluetooth и только после всего остального.
    fn pump_maps(&mut self, now: Now, outcome: &mut Outcome) {
        let neighbours = self.mesh.bluetooth_neighbours().into_iter().map(|(id, idle)| Neighbour { id, idle });
        let neighbours: Vec<Neighbour> = neighbours.collect();
        let moment = self.moment(now);
        for (peer, message) in self.sharing.pump(&neighbours, self.world.keys().maps(), moment) {
            let outputs = self.mesh.send_extra(peer, message, now.steady_ms);
            self.apply(outputs, now, outcome);
        }
        outcome.changed |= self.sharing.take_changed();
    }

    // --- Сервер отряда

    fn current_server(&self) -> Option<CurrentServer> {
        // Компьютер знает о себе сам, чужие слова ему не указ.
        let squad = if self.role == Role::Server { None } else { self.world.server() };
        self.server.current(squad, self.world.me())
    }

    /// `share`: сразу рассказать отряду. Новичок с этим не спешит: он ещё не знает, что решил отряд.
    pub fn connect_server(&mut self, card: ServerCard, share: bool, now: Now) {
        self.server.connect(card, self.stamp(now));
        self.server_unsaved = true;
        if share {
            self.share_server(true, now);
        }
    }

    pub fn disconnect_server(&mut self) {
        if let Some(server) = self.current_server() {
            self.server.disconnect(server.card.key);
            self.server_unsaved = true;
        }
    }

    pub fn share_server(&mut self, on: bool, now: Now) {
        let Some(server) = self.current_server() else { return };
        let allowed = on || server.shared_by == Some(self.world.me()) || self.is_captain(now);
        if allowed && server.shared_by.is_some() != on {
            self.publish_server(ServerNote { card: server.card, removed: !on }, now);
        }
    }

    /// Компьютер называет свои адреса. Если отряд его уже знает, сразу узнает и новые.
    pub fn announce_server(&mut self, card: ServerCard, now: Now) {
        let known = self.world.server().map(|view| view.note);
        if known.is_some_and(|note| !note.removed && note.card.key == card.key && note.card != card) {
            self.publish_server(ServerNote { card: card.clone(), removed: false }, now);
        }
        self.server.connect(card, self.stamp(now));
        self.server_unsaved = true;
    }

    fn publish_server(&mut self, note: ServerNote, now: Now) {
        let stamp = self.stamp(now);
        self.publish(|world| world.publish_server(note, stamp));
    }

    /// Я на связи с сервером, а отряд о нём ещё ни разу не слышал.
    fn tell_about_server(&mut self, now: Now) {
        let linked = self.mesh.report(now.steady_ms).iter().any(|link| link.kind == LinkKind::Server && link.in_step);
        if self.role == Role::Phone && linked && self.world.server().is_none() {
            self.share_server(true, now);
        }
    }

    // --- Частота обмена

    /// Одинаковую частоту слышат все: действует последняя запись. Делать её могут только капитан и сервер.
    pub fn set_pace(&mut self, pace: Pace, now: Now) {
        let allowed = !self.solo && (self.role == Role::Server || self.is_captain(now));
        if allowed && pace.is_valid() && pace != self.world.pace() {
            self.publish_pace(pace, now);
        }
    }

    fn publish_pace(&mut self, pace: Pace, now: Now) {
        let stamp = self.stamp(now);
        self.publish(|world| world.publish_pace(pace, stamp));
    }

    // --- Код отряда

    pub fn is_captain(&self, now: Now) -> bool {
        !self.solo && self.world.captain(self.stamp(now)) == Some(self.world.me())
    }

    /// Мне новый код не прислали: войти можно только заново, уже другим игроком.
    pub fn is_locked_out(&self, now: Now) -> bool {
        self.world.key_news(self.stamp(now)) == KeyNews::LockedOut
    }

    pub fn change_code(&mut self, remove: &[PlayerId], now: Now, outcome: &mut Outcome) {
        let (stamp, pace) = (self.stamp(now), self.world.pace());
        let NewCode { secret, epoch, .. } = self.world.change_code(remove, stamp);
        // Частоту мог задать тот, кого сейчас исключили. Отряду она остаётся прежней.
        if self.world.pace() != pace {
            self.publish_pace(pace, now);
        }
        self.enter_code(secret, epoch, now, outcome);
    }

    /// Догоняет отряд, если капитан сменил код.
    fn follow_code(&mut self, now: Now, outcome: &mut Outcome) {
        match self.world.key_news(self.stamp(now)) {
            KeyNews::Fresh { secret, epoch } => {
                self.world.adopt_key(&secret, epoch);
                self.enter_code(secret, epoch, now, outcome);
            }
            KeyNews::Rival { removed } => self.change_code(&removed, now, outcome),
            KeyNews::Nothing | KeyNews::LockedOut => {}
        }
    }

    fn enter_code(&mut self, secret: [u8; 32], epoch: u16, now: Now, outcome: &mut Outcome) {
        self.invite = Invite { secret, epoch, ..self.invite.clone() };
        self.code_unsaved = true;
        outcome.changed = true;
        let outputs = self.mesh.code_changed(&self.world, now.steady_ms);
        self.apply(outputs, now, outcome);
    }

    pub fn fix(&mut self, fix: Fix, now: Now, outcome: &mut Outcome) {
        let position = Position {
            point: GeoPoint { lat: fix.lat, lon: fix.lon },
            course: fix.course,
            speed: fix.speed,
            accuracy: fix.accuracy,
        };
        if !position.point.is_valid() {
            return;
        }
        let stamp = self.stamp(now);
        // На ходу каждый шаг настоящий, а у стоящего человека место дрожит в пределах погрешности.
        let min_step = if fix.speed >= WALKING_SPEED { WALKING_STEP_M } else { fix.accuracy.max(STANDING_STEP_M) };
        outcome.changed |= self.world.walk(position.point, stamp, min_step) && self.watch_me;
        if self.tracker.accept(position, self.world.pace(), now.steady_ms) {
            self.publish(|world| world.publish_position(position, stamp));
            self.pump(now, outcome);
            outcome.changed = true;
        }
    }

    // --- Сеть

    pub fn peer_seen(&mut self, peer: PlayerId, rssi: Option<i8>, now: Now) {
        self.mesh.peer_seen(peer, rssi, now.steady_ms);
    }

    pub fn connect_failed(&mut self, peer: PlayerId, now: Now) {
        self.mesh.connect_failed(peer, now.steady_ms);
    }

    pub fn link_rssi(&mut self, link: LinkId, rssi: i8) {
        self.mesh.link_rssi(link, rssi);
    }

    pub fn link_up(&mut self, link: LinkId, kind: LinkKind, mtu: usize, now: Now, outcome: &mut Outcome) {
        let outputs = self.mesh.link_up(link, kind, mtu, &self.world, now.steady_ms);
        self.apply(outputs, now, outcome);
    }

    pub fn link_down(&mut self, link: LinkId, now: Now, outcome: &mut Outcome) {
        let outputs = self.mesh.link_down(link, now.steady_ms);
        self.apply(outputs, now, outcome);
    }

    pub fn packet(&mut self, link: LinkId, packet: &[u8], now: Now, outcome: &mut Outcome) {
        let outputs = self.mesh.packet(link, packet, &self.world, now.steady_ms);
        self.apply(outputs, now, outcome);
        // Сервер склеивает новости за секунду: иначе каждый пакет одного телефона будил бы все остальные.
        if self.role == Role::Phone {
            self.pump(now, outcome);
        }
    }

    pub fn pump(&mut self, now: Now, outcome: &mut Outcome) {
        let outputs = self.mesh.pump(&self.world, now.steady_ms);
        self.apply(outputs, now, outcome);
        self.pump_maps(now, outcome);
    }

    pub fn tick(&mut self, store: &mut Store, now: Now, outcome: &mut Outcome) -> Result<(), StoreError> {
        let stamp = self.stamp(now);
        self.keep_alive(stamp);
        self.vouch_for_newcomers(stamp);
        self.tell_about_server(now);
        let outputs = self.mesh.tick(&self.world, now.steady_ms);
        self.apply(outputs, now, outcome);
        self.pump_maps(now, outcome);
        outcome.changed |= self.sharing.take_progress();
        self.save(store)?;
        if stamp.since(self.last_sweep) >= SWEEP_EVERY_SECS {
            self.last_sweep = stamp;
            let forgotten = self.world.sweep(stamp);
            store.delete_cells(self.id, &forgotten)?;
        }
        Ok(())
    }

    pub fn save(&mut self, store: &mut Store) -> Result<(), StoreError> {
        if self.code_unsaved {
            let records: Vec<Record> = self.world.records().cloned().collect();
            store.change_code(self.id, &self.invite.encode(), &records)?;
            self.code_unsaved = false;
            self.unsaved.clear();
        }
        if self.server_unsaved {
            self.server.save(store, self.id)?;
            self.server_unsaved = false;
        }
        if !self.unsaved.is_empty() {
            store.save_cells(self.id, &self.unsaved)?;
            self.unsaved.clear();
        }
        Ok(())
    }

    // --- Снимок

    pub fn snapshot(&self, now: Now) -> GameSnapshot {
        let stamp = self.stamp(now);
        let server = self.current_server();
        let public = server.as_ref().filter(|server| self.role == Role::Server || server.shared_by.is_some());
        let code = Code { invite: Some(self.invite.clone()), server: public.map(|server| server.card.clone()) };
        GameSnapshot {
            id: self.id.0,
            name: self.invite.name.clone(),
            solo: self.solo,
            code: code.encode(),
            link: code.link(),
            server: server.map(|server| self.show_server(server)),
            me: self.world.me().0,
            captain: self.world.captain(stamp).filter(|_| !self.solo).map(|id| id.0),
            pace: self.show_pace(),
            locked_out: self.is_locked_out(now),
            trails_on: self.watch_all,
            my_trail_on: self.watch_me,
            players: self.world.players().into_iter().map(|player| self.show_player(player)).collect(),
            markers: self.world.markers(stamp).into_iter().map(|marker| self.show_marker(marker)).collect(),
            offers: self.sharing.offers().map(|(offer, stage)| show_offer(offer, stage)).collect(),
        }
    }

    fn show_server(&self, server: CurrentServer) -> ServerSnapshot {
        ServerSnapshot {
            card: show_card(&server.card),
            files_key: STANDARD.encode(self.world.keys().files_key()),
            shared: server.shared_by.is_some(),
            shared_by: server.shared_by.map(|player| player.0),
            waiting: self.mesh.waiting_for_server(&self.world),
        }
    }

    fn show_pace(&self) -> PaceSnapshot {
        let (pace, set) = (self.world.pace(), self.world.pace_set());
        PaceSnapshot {
            rule: pace.into(),
            fresh_ms: u64::from(pace.fresh_secs()) * 1000,
            set_by: set.map(|view| view.author.0),
            set_at: set.map(|view| self.unix_ms(view.at)),
        }
    }

    fn show_player(&self, player: PlayerView) -> PlayerSnapshot {
        let link = self.mesh.neighbours().find(|(peer, _)| *peer == player.id).map(|(_, quality)| match quality {
            LinkQuality::Good => LinkState::Good,
            LinkQuality::Weak => LinkState::Weak,
        });
        let route = self.routes.get(&player.id).copied().unwrap_or_default();
        let trail_on = if player.id == self.world.me() {
            self.watch_me
        } else {
            self.watch_all || self.watched.contains(&player.id)
        };
        let trail = if trail_on { self.show_trail(player.id) } else { Vec::new() };
        let position = player.position.map(|(position, _)| position);
        PlayerSnapshot {
            id: player.id.0,
            callsign: player.callsign,
            color: player.paint.into(),
            server: player.server,
            vitals: VitalsSnapshot::new(player.vitals, player.look),
            vitals_since: player.vitals_since.map(|since| self.unix_ms(since)),
            place: position.map(|position| place(position.point)),
            course: position.and_then(|position| position.course),
            speed: position.map_or(0.0, |position| position.speed),
            accuracy: position.map_or(0.0, |position| position.accuracy),
            place_at: player.position.map(|(_, at)| self.unix_ms(at)),
            last_heard: self.unix_ms(player.last_heard),
            link,
            by_bluetooth: route.bluetooth.map(|at| self.unix_ms(at)),
            by_server: route.server.map(|at| self.unix_ms(at)),
            trail_on,
            trail,
        }
    }

    fn show_trail(&self, player: PlayerId) -> Vec<TrailSnapshot> {
        let paint = |vitals| {
            let look = self.world.look_of(player, vitals).filter(|_| vitals != VitalsId::ALIVE);
            look.map(|look| look.paint.into())
        };
        let show = |TrailPiece { vitals, points }| TrailSnapshot {
            vitals: vitals.0,
            paint: paint(vitals),
            points: points.into_iter().map(place).collect(),
        };
        self.world.trail_of(player).into_iter().map(show).collect()
    }

    pub fn links(&self, now: Now) -> LinksSnapshot {
        let links = self.mesh.report(now.steady_ms).into_iter().map(|link| LinkSnapshot {
            peer: link.peer.map(|peer| peer.0),
            callsign: link.peer.and_then(|peer| Some(self.world.profile_of(peer)?.callsign.clone())),
            outgoing: link.kind == (LinkKind::Bluetooth { outgoing: true }),
            server: link.kind == LinkKind::Server,
            in_step: link.in_step,
            rssi: link.rssi,
            age_ms: link.age,
            sent_bytes: link.sent_bytes,
            received_bytes: link.received_bytes,
        });
        LinksSnapshot { links: links.collect(), records: self.world.records().count(), epoch: self.world.epoch() }
    }

    fn show_marker(&self, view: MarkerView) -> MarkerSnapshot {
        let (kind, title, picture) = match view.marker.sign {
            MarkerSign::Common(kind) => (Some(kind.into()), None, None),
            MarkerSign::Own { picture, title } => (None, Some(title), Some(picture)),
        };
        MarkerSnapshot {
            author: view.author.0,
            slot: view.slot,
            kind,
            title,
            picture: picture.filter(|id| self.world.has_picture(*id)).map(|id| hex(&id.0)),
            place: place(view.marker.point),
            author_callsign: self.world.profile_of(view.author).map(|profile| profile.callsign.clone()),
            expires_at: self.unix_ms(view.expires),
        }
    }

    // --- Внутреннее

    fn apply(&mut self, outputs: Vec<Output>, now: Now, outcome: &mut Outcome) {
        for output in outputs {
            match output {
                Output::Connect(peer) => outcome.actions.push(Action::Connect { peer: peer.0 }),
                Output::Disconnect(link) => outcome.actions.push(Action::Disconnect { link: link.0 }),
                Output::Send { link, packet } => {
                    outcome.actions.push(Action::Send { link: link.0, data: STANDARD.encode(packet) });
                }
                Output::Received { by_server, records } => {
                    outcome.changed |= self.note_route(&records, by_server, now);
                    let code_news = records.iter().any(|record| record.key.kind == CellKind::KeyChange);
                    outcome.changed |= self.receive(records, now);
                    if code_news {
                        self.follow_code(now, outcome);
                    }
                }
                Output::Extra { peer, message } => {
                    let moment = self.moment(now);
                    let key = |player| self.world.profile_of(player).map(|profile| profile.public_key);
                    self.sharing.hear(peer, &message, self.world.keys().maps(), key, moment);
                }
                Output::LinksChanged => outcome.changed = true,
            }
        }
    }

    /// Запоминает, каким путём дошли новости. `true`: по этому пути о ком-то давно ничего не было.
    fn note_route(&mut self, records: &[Record], by_server: bool, now: Now) -> bool {
        let (stamp, patience) = (self.stamp(now), self.world.pace().fresh_secs());
        let mut opened = false;
        for Record { key, stamp: at, .. } in records {
            let route = self.routes.entry(key.author).or_default();
            let newest = if by_server { &mut route.server } else { &mut route.bluetooth };
            opened |= stamp.since(*at) < patience && newest.map_or(true, |newest| stamp.since(newest) >= patience);
            *newest = (*newest).max(Some(*at));
        }
        opened
    }

    fn receive(&mut self, records: Vec<Record>, now: Now) -> bool {
        let stamp = self.stamp(now);
        let before = self.unsaved.len();
        for record in records {
            if self.world.merge(record.clone(), stamp) == Merge::Accepted {
                self.unsaved.push(record);
            }
        }
        self.unsaved.len() > before
    }

    fn publish(&mut self, make: impl FnOnce(&mut World) -> Record) {
        let record = make(&mut self.world);
        self.unsaved.push(record);
    }

    fn paint(&self, color: Option<PaintType>) -> Paint {
        color.map_or(Paint::of(self.world.me()), Into::into)
    }

    fn introduce(&mut self, callsign: &str, paint: Paint, joined: Stamp, left: bool, now: Now) {
        let me = self.world.me();
        let profile = Profile {
            public_key: self.world.my_public_key(),
            joined,
            left,
            server: self.role == Role::Server,
            callsign: trim(callsign, Profile::MAX_CALLSIGN_BYTES),
            paint,
        };
        if self.world.profile_of(me) != Some(&profile) {
            let stamp = self.stamp(now);
            self.publish(|world| world.publish_profile(profile, stamp));
        }
    }

    /// Если GPS молчит, напоминаем, что мы на связи.
    fn keep_alive(&mut self, stamp: Stamp) {
        let (me, patience) = (self.world.me(), self.world.pace().fresh_secs());
        let silent = self.world.last_heard(me).map_or(true, |heard| stamp.since(heard) >= patience);
        if silent {
            if let Some(status) = self.world.status_of(me) {
                self.publish(|world| world.publish_status(status, stamp));
            }
        }
    }

    /// Время входа записывает не сам новичок, а первый, кто с ним соединился.
    fn vouch_for_newcomers(&mut self, stamp: Stamp) {
        let newcomers: Vec<PlayerId> =
            self.mesh.neighbours().map(|(peer, _)| peer).filter(|peer| self.world.needs_vouch(*peer)).collect();
        for newcomer in newcomers {
            self.publish(|world| world.publish_vouch(newcomer, stamp));
        }
    }

    fn find_marker(&self, author: PlayerId, slot: u16, stamp: Stamp) -> Option<MarkerView> {
        self.world.markers(stamp).into_iter().find(|view| (view.author, view.slot) == (author, slot))
    }

    fn stamp(&self, now: Now) -> Stamp {
        let secs = (now.unix_ms / 1000).saturating_sub(u64::from(self.invite.starts_at));
        Stamp::from_secs(u32::try_from(secs).unwrap_or(u32::MAX))
    }

    fn moment(&self, now: Now) -> Moment {
        Moment { steady: now.steady_ms, stamp: self.stamp(now) }
    }

    fn unix_ms(&self, stamp: Stamp) -> u64 {
        (u64::from(self.invite.starts_at) + u64::from(stamp.secs())) * 1000
    }
}

fn place(point: GeoPoint) -> Place {
    Place { lat: point.lat, lon: point.lon }
}

fn show_offer(offer: &MapOffer, stage: Stage) -> OfferSnapshot {
    let (state, progress) = match stage {
        Stage::Offered => (OfferState::Offered, 0.0),
        Stage::Loading(progress) => (OfferState::Loading, progress),
        Stage::Done => (OfferState::Done, 1.0),
        Stage::Failed(progress) => (OfferState::Failed, progress),
    };
    OfferSnapshot {
        map: hex(&offer.map),
        name: offer.name.clone(),
        bytes: u64::from(offer.bytes),
        author: offer.author.0,
        place: offer.place.map(Into::into),
        opacity: offer.opacity,
        state,
        progress,
    }
}

/// Обрезает текст до предела формата, не разрывая букву пополам.
pub(crate) fn trim(text: &str, max_bytes: usize) -> String {
    let mut end = text.len().min(max_bytes);
    while !text.is_char_boundary(end) {
        end -= 1;
    }
    text[..end].to_owned()
}

fn uuid_text(bytes: [u8; 16]) -> String {
    let hex = hex(&bytes);
    format!("{}-{}-{}-{}-{}", &hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..])
}
