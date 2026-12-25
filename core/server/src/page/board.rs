use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use meshmap_engine::{GameSnapshot, LinkState, MarkerSnapshot, Place, PlayerSnapshot, TrailSnapshot, VitalsType};
use qrcode::{Color, EcLevel, QrCode};
use serde::Serialize;
use tokio::sync::watch;
use tokio::time::{interval, sleep};

use crate::app::{App, Reach, DEFAULT_CALLSIGN};
use crate::phones::Came;
use crate::clock::unix_ms;
use crate::system::computer_name;

/// Чаще человек всё равно не заметит.
const PAUSE: Duration = Duration::from_millis(250);
/// Кто молчит дольше, тот не на связи. Стоящий телефон отзывается раз в 30 секунд.
const SILENCE_MS: u64 = 60_000;

/// Разделы состояния, уже готовые к отправке. Собираются один раз на все открытые вкладки.
pub type Sections = BTreeMap<&'static str, Arc<str>>;

pub struct Board {
    app: Arc<App>,
    sections: watch::Sender<Arc<Sections>>,
    qr: Mutex<Option<Qr>>,
}

#[derive(Clone)]
struct Qr {
    link: String,
    code: Arc<QrView>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProgramView {
    version: &'static str,
    computer: String,
    callsign: String,
    now: u64,
    games: Vec<GameLine>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct GameLine {
    id: i64,
    name: String,
    opened_at: u64,
    ends_at: u64,
    can_resume: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct GameView<'a> {
    id: i64,
    name: &'a str,
    solo: bool,
    me: u32,
    captain: Option<u32>,
    locked_out: bool,
    trails_on: bool,
    players: Vec<PlayerView<'a>>,
    markers: &'a [MarkerSnapshot],
}

/// Каким путём от игрока приходят данные.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
enum Way {
    /// Телефон сам подключён к серверу.
    Server,
    /// Через чужой телефон, а до него по Bluetooth.
    Bluetooth,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct PlayerView<'a> {
    id: u32,
    callsign: Option<&'a str>,
    /// Номер в общей с телефоном палитре.
    color: u8,
    vitals: VitalsType,
    vitals_since: Option<u64>,
    place: Option<Place>,
    heading: Option<f64>,
    speed: f64,
    accuracy: f64,
    place_at: Option<u64>,
    last_heard: u64,
    /// `null`: не на связи.
    way: Option<Way>,
    weak: bool,
    trail_on: bool,
    trail: &'a [TrailSnapshot],
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ServerView {
    running: bool,
    started_at: Option<u64>,
    /// Телефоны, подключённые сами.
    phones: usize,
    /// Игроки, которых видно через них по Bluetooth.
    through: usize,
    sent: u64,
    received: u64,
    local_address: Option<String>,
    link: Option<String>,
    reach: Reach,
    /// Хоть один телефон уже подключался.
    had_phones: bool,
    qr: Option<Arc<QrView>>,
    link_changed: bool,
    keep_awake: bool,
    autostart: bool,
}

/// Квадраты кода строкой из `0` и `1`, ряд за рядом. Рисует его страница.
#[derive(Serialize)]
struct QrView {
    side: usize,
    cells: String,
}

impl Board {
    pub fn start(app: Arc<App>) -> Arc<Self> {
        let board = Arc::new(Self { app, sections: watch::channel(Arc::default()).0, qr: Mutex::default() });
        tokio::spawn(board.clone().keep_fresh());
        board
    }

    pub fn watch(&self) -> watch::Receiver<Arc<Sections>> {
        self.refresh();
        self.sections.subscribe()
    }

    async fn keep_fresh(self: Arc<Self>) {
        let app = &self.app;
        let mut state = app.core.watch();
        let (mut own, mut phones, mut maps) = (app.changes(), app.phones.changes(), app.maps.changes());
        let (mut offline, mut tunnel, mut update) = (app.tiles.regions().changes(), app.tunnel.changes(), app.update.changes());
        // Счётчики и «не на связи» меняются сами по себе, без событий.
        let mut ticks = interval(Duration::from_secs(1));
        loop {
            tokio::select! {
                changed = state.changed() => if changed.is_err() { return },
                _ = own.changed() => {}
                _ = phones.changed() => {}
                _ = maps.changed() => {}
                _ = offline.changed() => {}
                _ = tunnel.changed() => {}
                _ = update.changed() => {}
                _ = ticks.tick() => {}
            }
            if self.sections.receiver_count() > 0 {
                self.refresh();
            }
            sleep(PAUSE).await;
        }
    }

    fn refresh(&self) {
        let fresh = self.collect();
        self.sections.send_if_modified(|shown| {
            let changed = **shown != fresh;
            if changed {
                *shown = Arc::new(fresh);
            }
            changed
        });
    }

    fn collect(&self) -> Sections {
        let app = &self.app;
        let snapshot = app.core.snapshot();
        let game = snapshot.game.as_ref().map(|game| self.game(game));
        let through = game.as_ref().map_or(0, |game| game.players.iter().filter(|player| matches!(player.way, Some(Way::Bluetooth))).count());
        let games = snapshot.games.iter().map(|game| GameLine {
            id: game.id,
            name: game.name.clone(),
            opened_at: game.opened_at,
            ends_at: game.ends_at,
            can_resume: game.can_resume,
        });
        let program = ProgramView {
            version: env!("CARGO_PKG_VERSION"),
            computer: computer_name(),
            callsign: snapshot.callsign.clone().unwrap_or_else(|| DEFAULT_CALLSIGN.into()),
            // До минуты: страница сверяет по нему часы, а чаще слать раздел незачем.
            now: unix_ms() / 60_000 * 60_000,
            games: games.collect(),
        };
        Sections::from([
            ("program", json(&program)),
            ("game", json(&game)),
            ("server", json(&self.server(through))),
            ("tunnel", json(&app.tunnel.view())),
            ("maps", json(&app.maps.list(snapshot.game.as_ref().map(|game| game.id)))),
            ("offline", json(&app.tiles.regions().view(app.settings.get().save_viewed))),
            ("update", json(&app.update.phase())),
        ])
    }

    fn game<'a>(&self, game: &'a GameSnapshot) -> GameView<'a> {
        let connected = self.app.phones.players();
        let now = unix_ms();
        let view = |player: &'a PlayerSnapshot| {
            // Без единого подключённого телефона новостей по Bluetooth ждать не от кого.
            let heard = now.saturating_sub(player.last_heard) < SILENCE_MS && !connected.is_empty();
            let way = match () {
                () if connected.contains(&player.id) => Some(Way::Server),
                () if heard => Some(Way::Bluetooth),
                () => None,
            };
            PlayerView {
                id: player.id,
                callsign: player.callsign.as_deref(),
                color: player.color,
                vitals: player.vitals,
                vitals_since: player.vitals_since,
                place: player.place,
                heading: player.heading,
                speed: player.speed,
                accuracy: player.accuracy,
                place_at: player.place_at,
                last_heard: player.last_heard,
                way,
                weak: player.link == Some(LinkState::Weak),
                trail_on: player.trail_on,
                trail: &player.trail,
            }
        };
        GameView {
            id: game.id,
            name: &game.name,
            solo: game.solo,
            me: game.me,
            captain: game.captain,
            locked_out: game.locked_out,
            trails_on: game.trails_on,
            players: game.players.iter().filter(|player| !player.server && player.id != game.me).map(view).collect(),
            markers: &game.markers,
        }
    }

    fn server(&self, through: usize) -> ServerView {
        let app = &self.app;
        let (settings, traffic, link) = (app.settings.get(), app.traffic(), app.link());
        ServerView {
            running: app.is_running(),
            started_at: app.started_at(),
            phones: app.phones.players().len(),
            through,
            sent: traffic.sent,
            received: traffic.received,
            local_address: app.local_address(),
            qr: link.as_deref().and_then(|link| self.qr(link)),
            link,
            reach: app.reach(),
            had_phones: app.phones.came() != Came::default(),
            link_changed: app.link_changed(),
            keep_awake: settings.keep_awake,
            autostart: app.autostart.is_on(),
        }
    }

    fn qr(&self, link: &str) -> Option<Arc<QrView>> {
        let mut known = self.qr.lock().unwrap();
        if let Some(qr) = known.as_ref().filter(|qr| qr.link == link) {
            return Some(qr.code.clone());
        }
        let code = QrCode::with_error_correction_level(link, EcLevel::L).ok()?;
        let cells = code.to_colors().into_iter().map(|cell| if cell == Color::Dark { '1' } else { '0' }).collect();
        let code = Arc::new(QrView { side: code.width(), cells });
        *known = Some(Qr { link: link.to_owned(), code: code.clone() });
        Some(code)
    }
}

fn json(value: &impl Serialize) -> Arc<str> {
    serde_json::to_string(value).expect("строки и числа всегда становятся JSON").into()
}
