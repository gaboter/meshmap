//! Программа целиком: из чего собрана и что умеет делать по просьбе человека или телефона.

use std::net::{IpAddr, Ipv4Addr};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use meshmap_crypto::Code;
use meshmap_engine::{Event, GameSnapshot, Refusal};
use meshmap_proto::ServerCard;
use serde::Serialize;
use tokio::sync::watch;
use tokio::time::{interval, sleep, timeout};

use crate::clock::unix_ms;
use crate::core::{Core, Refused};
use crate::history::{History, Recorder};
use crate::journal::{self, Part};
use crate::maps::{Maps, SharedMap};
use crate::phones::{Door, Letter, Phones, TrafficNow};
use crate::seal::Seal;
use crate::search::Search;
use crate::settings::Settings;
use crate::system::autostart::Autostart;
use crate::system::awake::Awake;
use crate::system::firewall::{self, Consent, Gate};
use crate::system::{adapters, computer_name};
use crate::tiles::Tiles;
use crate::tunnel::Tunnel;
use crate::update::Update;

/// Как компьютер называется в отряде, пока человек не решил иначе.
pub const DEFAULT_CALLSIGN: &str = "Штаб";
const MAX_NAME: usize = 60;
/// Столько же живёт отряд, созданный на телефоне.
const GAME_SECS: u32 = 7 * 24 * 3600;
const ADDRESSES_EVERY: Duration = Duration::from_secs(5);
const FIREWALL_EVERY: Duration = Duration::from_secs(10);
/// Когда подключаются сразу все, письма не рассылаются на каждого отдельно.
const STATUS_EVERY: Duration = Duration::from_millis(500);
/// Пока карту двигают раз за разом, отряду о ней не пишем.
const MAPS_SETTLE: Duration = Duration::from_secs(1);

pub type Failure = Box<dyn std::error::Error + Send + Sync>;

pub struct Config {
    pub folder: PathBuf,
    /// Где ждать телефоны: обычно на всех интерфейсах, при проверках только на этом компьютере.
    pub host: IpAddr,
    pub ports: Ports,
    /// Программу запустила Windows, а не человек.
    pub autostart: bool,
}

/// С каких портов начинать. Занятый пропускаем и берём следующий.
#[derive(Debug, Clone, Copy)]
pub struct Ports {
    pub page: u16,
    pub phones: u16,
}

impl Default for Ports {
    fn default() -> Self {
        Self { page: 47700, phones: 47800 }
    }
}

/// Попадёт ли телефон к серверу по коду на экране.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Reach {
    /// Препятствий не видно.
    Clear,
    /// Все адреса ведут на этот же компьютер: нет сети или запуск проверочный.
    OnlyHere,
    /// Брандмауэр не пускает: нет разрешения.
    NoRule,
    /// Брандмауэр не пускает: есть запрет.
    Forbidden,
}

pub struct App {
    pub folder: PathBuf,
    pub settings: Arc<Settings>,
    pub core: Core,
    pub phones: Arc<Phones>,
    pub door: Door,
    pub history: History,
    pub maps: Maps,
    pub tiles: Tiles,
    pub tunnel: Arc<Tunnel>,
    pub search: Search,
    pub update: Arc<Update>,
    pub autostart: Autostart,
    pub ports: Ports,
    host: IpAddr,
    gate: Mutex<Gate>,
    work: Mutex<Work>,
    /// Запуск, остановка и смена игры идут строго по одному.
    turn: tokio::sync::Mutex<()>,
    changes: watch::Sender<()>,
}

/// Сервер прямо сейчас.
#[derive(Default)]
struct Work {
    /// `None`: сервер остановлен.
    started_at: Option<u64>,
    addresses: Vec<String>,
    /// Игра, которой уже назвали нынешние адреса.
    announced: Option<i64>,
    /// Ссылка, которую отряд получил раньше, больше не работает, а новую ещё не скопировали.
    link_changed: bool,
    /// Счётчик на момент запуска: на странице видно только эту работу.
    before: TrafficNow,
    awake: Option<Awake>,
}

/// Что вышло, когда телефон передал компьютеру отряд.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Handover {
    Done,
    /// У компьютера уже другой отряд.
    Busy,
    Ended,
    Unreadable,
}

/// Почему просьба не выполнена. Текст видит человек.
#[derive(Debug)]
pub struct Problem(pub String);

impl From<Refused> for Problem {
    fn from(refused: Refused) -> Self {
        Self(match refused {
            Refused::By(Refusal::GameEnded) => "Отряд больше не действует".into(),
            _ => "Не получилось. Подробности в журнале.".into(),
        })
    }
}

impl App {
    pub async fn start(config: Config) -> Result<Arc<Self>, Failure> {
        let Config { folder, host, ports, autostart } = config;
        std::fs::create_dir_all(&folder)?;
        let settings = Arc::new(Settings::open(folder.join("settings.json"))?);
        let phones = Arc::new(Phones::default());
        let history = History::open(&folder.join("history.db"))?;
        let recorder = Recorder::open(&folder.join("history.db"))?;
        // Прошлый раз программу не закрывали, а выключили. Отряд ждать не должен.
        let resume = autostart || settings.get().running;
        let core = Core::start(folder.join("games.db"), resume, phones.clone(), recorder)?;
        let app = Arc::new(Self {
            core,
            door: Door::default(),
            history,
            maps: Maps::open(folder.join("maps"))?,
            tiles: Tiles::new(),
            tunnel: Tunnel::new(folder.join("xtunnel"), settings.clone(), phones.clone()),
            search: Search::new(),
            update: Update::new(folder.clone()),
            autostart: Autostart::default(),
            ports,
            host,
            gate: Mutex::new(Gate::Open),
            work: Mutex::default(),
            turn: tokio::sync::Mutex::new(()),
            changes: watch::channel(()).0,
            folder,
            settings,
            phones,
        });
        if app.game().is_some_and(|game| !game.solo) {
            app.run().await.map_err(|problem| problem.0)?;
        } else {
            app.wait_for_squad().await;
        }
        tokio::spawn(watch_addresses(app.clone()));
        tokio::spawn(watch_firewall(app.clone()));
        tokio::spawn(watch_game(app.clone()));
        tokio::spawn(send_status(app.clone()));
        tokio::spawn(send_maps(app.clone()));
        let old_maps = app.clone();
        tokio::task::spawn_blocking(move || old_maps.maps.finish_old());
        Ok(app)
    }

    // --- Что происходит

    pub fn game(&self) -> Option<GameSnapshot> {
        self.core.snapshot().game.clone()
    }

    pub fn is_running(&self) -> bool {
        self.started_at().is_some()
    }

    pub fn started_at(&self) -> Option<u64> {
        self.work.lock().unwrap().started_at
    }

    pub fn link_changed(&self) -> bool {
        self.work.lock().unwrap().link_changed
    }

    /// Сколько отправлено и принято с тех пор, как сервер запустили.
    pub fn traffic(&self) -> TrafficNow {
        let (now, before) = (self.phones.traffic(), self.work.lock().unwrap().before);
        TrafficNow { sent: now.sent - before.sent, received: now.received - before.received, by_link: now.by_link - before.by_link }
    }

    pub fn changes(&self) -> watch::Receiver<()> {
        self.changes.subscribe()
    }

    /// Ссылка и код: с отрядом или пока без него. `None`: телефоны сейчас не ждут.
    pub fn link(&self) -> Option<String> {
        if self.is_running() {
            return self.game()?.link;
        }
        self.door.port()?;
        Code { invite: None, server: Some(self.card()) }.link()
    }

    /// Ключ карт, журналов и писем. Меняется вместе с кодом отряда.
    pub fn files_seal(&self) -> Option<Seal> {
        let key = STANDARD.decode(self.files_key()?).ok()?;
        Some(Seal::new(&key.try_into().ok()?))
    }

    /// Через туннель приходят с этого же компьютера, по Wi-Fi никогда.
    pub fn came_by_link(&self, from: IpAddr) -> bool {
        from.is_loopback() && self.tunnel.is_on()
    }

    /// Письма, с которых начинается каждое соединение. По первому телефон узнаёт свой сервер.
    pub fn letters(&self) -> Vec<String> {
        let Some(seal) = self.files_seal() else { return Vec::new() };
        vec![Letter::Status { phones: &self.phones.players() }.sealed(&seal), Letter::Maps { maps: &self.maps.shared() }.sealed(&seal)]
    }

    fn files_key(&self) -> Option<String> {
        Some(self.game()?.server?.files_key)
    }

    /// Письмо всем, кто уже представился.
    fn send_letter(&self, letter: &Letter) {
        if let Some(seal) = self.files_seal() {
            self.phones.send_to_known(&letter.sealed(&seal));
        }
    }

    pub fn reach(&self) -> Reach {
        let addresses = self.addresses();
        if !addresses.is_empty() && addresses.iter().all(|address| address.starts_with("http://127.")) {
            return Reach::OnlyHere;
        }
        match *self.gate.lock().unwrap() {
            // Телефон из этой сети уже дошёл, значит, правила мы поняли неверно.
            _ if self.phones.had_wifi() => Reach::Clear,
            Gate::Open => Reach::Clear,
            Gate::NoRule => Reach::NoRule,
            Gate::Forbidden => Reach::Forbidden,
        }
    }

    pub fn local_address(&self) -> Option<String> {
        let port = self.door.port()?;
        Some(format!("{}:{port}", self.local_addresses().first()?))
    }

    // --- Чего хочет человек

    pub async fn create_squad(self: &Arc<Self>, name: &str, computer: &str) -> Result<(), Problem> {
        let _turn = self.turn.lock().await;
        let name = tidy(name).ok_or_else(|| Problem("Придумайте название".into()))?;
        let callsign = tidy(computer).unwrap_or_else(|| DEFAULT_CALLSIGN.into());
        self.leave_now().await?;
        self.core.request(Event::SetCallsign { callsign }).await?;
        self.core.request(Event::CreateSquad { name, duration_secs: GAME_SECS }).await?;
        journal::info(Part::App, "squad_created", "Отряд создан", &[]);
        self.run().await
    }

    pub async fn open_game(self: &Arc<Self>, game: i64) -> Result<(), Problem> {
        let _turn = self.turn.lock().await;
        self.stop_now();
        self.core.request(Event::ResumeGame { game }).await?;
        journal::info(Part::App, "game_opened", "Открыли прежний отряд", &[("game", &game)]);
        self.run().await
    }

    pub async fn open_solo(self: &Arc<Self>) -> Result<(), Problem> {
        let _turn = self.turn.lock().await;
        self.leave_now().await?;
        self.door.close();
        Ok(self.core.request(Event::OpenSolo).await?)
    }

    /// К начальному экрану: выбрать другую игру или создать новую.
    pub async fn leave(self: &Arc<Self>) -> Result<(), Problem> {
        let _turn = self.turn.lock().await;
        self.leave_now().await?;
        self.wait_for_squad().await;
        Ok(())
    }

    pub async fn start_server(self: &Arc<Self>) -> Result<(), Problem> {
        let _turn = self.turn.lock().await;
        if self.is_running() || self.game().is_none_or(|game| game.solo) {
            return Ok(());
        }
        self.run().await
    }

    pub async fn stop_server(&self) {
        let _turn = self.turn.lock().await;
        self.stop_now();
    }

    /// Замолкает перед перезапуском. Сервер остаётся отмечен работающим, и новая программа его продолжит.
    pub async fn make_way(&self) {
        let _turn = self.turn.lock().await;
        self.hang_up();
    }

    pub fn keep_awake(&self, on: bool) {
        self.settings.change(|values| values.keep_awake = on);
        let mut work = self.work.lock().unwrap();
        work.awake = (on && work.started_at.is_some()).then(Awake::keep);
        drop(work);
        self.changes.send_replace(());
    }

    /// Новую ссылку скопировали, напоминать больше не о чем.
    pub fn link_seen(&self) {
        if let (Some(game), Some(first)) = (self.game(), self.addresses().first()) {
            self.remember_link(game.id, first);
        }
        self.work.lock().unwrap().link_changed = false;
        self.changes.send_replace(());
    }

    /// Просит Windows пускать телефоны. Соглашается или отказывается человек в её окне.
    pub async fn allow_phones(&self) -> Result<(), Problem> {
        let port = self.door.port().ok_or_else(|| Problem("Сначала запустите сервер".into()))?;
        let answer = tokio::task::spawn_blocking(move || firewall::ask(port)).await;
        self.look_at_firewall().await;
        match answer.map_err(std::io::Error::other).and_then(|answer| answer) {
            Ok(Consent::Given) if *self.gate.lock().unwrap() == Gate::Open => {
                journal::info(Part::Server, "firewall_allowed", "Брандмауэр пускает телефоны", &[("port", &port)]);
                Ok(())
            }
            Ok(Consent::Given) => Err(Problem("Правило добавлено, но Windows всё равно не пускает. Возможно, это запретил администратор.".into())),
            Ok(Consent::Declined) => {
                journal::info(Part::Server, "firewall_declined", "Человек не разрешил менять брандмауэр", &[]);
                Err(Problem("Вы не разрешили изменение. Телефоны из этой сети пока не подключатся.".into()))
            }
            Err(error) => {
                journal::error(Part::Server, "firewall_failed", "Правило брандмауэра не добавилось", &[("why", &error)]);
                Err(Problem("Windows не добавила разрешение. Подробности в журнале.".into()))
            }
        }
    }

    pub fn enable_tunnel(self: &Arc<Self>, key: Option<&str>) -> Result<(), Problem> {
        if let Some(key) = key {
            if !self.tunnel.save_key(key) {
                return Err(Problem("Это не похоже на ключ. Скопируйте его целиком.".into()));
            }
            self.tunnel.stop();
        }
        self.settings.change(|values| values.tunnel_on = true);
        self.start_tunnel();
        Ok(())
    }

    pub fn disable_tunnel(&self) {
        self.settings.change(|values| values.tunnel_on = false);
        self.tunnel.stop();
    }

    // --- Чего хочет телефон

    /// Телефон прислал код своего отряда компьютеру без отряда.
    pub async fn take_squad(self: &Arc<Self>, code: String) -> Handover {
        let _turn = self.turn.lock().await;
        let Ok(Code { invite: Some(invite), .. }) = Code::decode(&code) else { return Handover::Unreadable };
        if let Some(game) = self.game() {
            let same = Code::decode(&game.code).ok().and_then(|code| code.invite).is_some_and(|ours| ours.is_same_game(&invite));
            return if same { Handover::Done } else { Handover::Busy };
        }
        if self.core.snapshot().callsign.is_none() {
            let _ = self.core.request(Event::SetCallsign { callsign: DEFAULT_CALLSIGN.into() }).await;
        }
        // Чужой сервер из кода нам не нужен: сервер теперь мы.
        let joined = self.core.request(Event::JoinSquad { code: invite.encode() }).await;
        match joined {
            Ok(()) => {}
            Err(Refused::By(Refusal::GameEnded)) => return Handover::Ended,
            Err(_) => return Handover::Unreadable,
        }
        journal::info(Part::App, "squad_received", "Телефон передал отряд", &[]);
        if self.run().await.is_ok() { Handover::Done } else { Handover::Unreadable }
    }

    // --- Внутреннее

    async fn run(self: &Arc<Self>) -> Result<(), Problem> {
        let port = self.open_door().await?;
        let settings = self.settings.get();
        {
            let mut work = self.work.lock().unwrap();
            *work = Work {
                started_at: Some(unix_ms()),
                before: self.phones.traffic(),
                awake: settings.keep_awake.then(Awake::keep),
                ..Work::default()
            };
        }
        self.settings.change(|values| values.running = true);
        // Сначала туннель: пока он поднимается, прежняя ссылка ещё может заработать.
        if settings.tunnel_on {
            self.start_tunnel();
        }
        self.announce().await;
        journal::info(Part::Server, "server_started", "Сервер запущен", &[("port", &port)]);
        self.changes.send_replace(());
        Ok(())
    }

    fn stop_now(&self) {
        if !self.is_running() {
            return;
        }
        self.hang_up();
        self.settings.change(|values| values.running = false);
        journal::info(Part::Server, "server_stopped", "Сервер остановлен", &[]);
        self.changes.send_replace(());
    }

    fn hang_up(&self) {
        // Сначала это: иначе отряду успеют разослать пустой список адресов.
        *self.work.lock().unwrap() = Work::default();
        self.tunnel.stop();
        self.door.close();
        self.phones.disconnect_all();
    }

    async fn leave_now(&self) -> Result<(), Problem> {
        self.stop_now();
        if self.game().is_some() {
            self.core.request(Event::LeaveGame).await?;
        }
        Ok(())
    }

    /// Пока отряда нет, дверь открыта только ради того, чтобы телефон мог его передать.
    async fn wait_for_squad(self: &Arc<Self>) {
        if let Err(problem) = self.open_door().await {
            journal::error(Part::Server, "door_failed", "Порт для телефонов не открылся", &[("why", &problem.0)]);
        }
        self.changes.send_replace(());
    }

    async fn open_door(self: &Arc<Self>) -> Result<u16, Problem> {
        self.door.open(self, self.host, self.ports.phones).await.map_err(|error| Problem(format!("Порт для телефонов не открылся: {error}")))
    }

    fn start_tunnel(self: &Arc<Self>) {
        if let (true, Some(port)) = (self.is_running(), self.door.port()) {
            self.tunnel.start(port);
        }
    }

    async fn look_at_firewall(&self) {
        // Проверочному запуску на 127.0.0.1 брандмауэр не мешает.
        let Some(port) = self.door.port().filter(|_| !self.host.is_loopback()) else { return };
        match tokio::task::spawn_blocking(move || firewall::check(port)).await {
            Ok(Ok(gate)) => {
                let before = std::mem::replace(&mut *self.gate.lock().unwrap(), gate);
                if before != gate {
                    journal::info(Part::Server, "firewall", "Что говорит брандмауэр", &[("gate", &format!("{gate:?}"))]);
                    self.changes.send_replace(());
                }
            }
            Ok(Err(error)) => journal::warn(Part::Server, "firewall_unread", "Правила брандмауэра не прочитались", &[("why", &error)]),
            Err(_) => {}
        }
    }

    fn local_addresses(&self) -> Vec<Ipv4Addr> {
        match self.host {
            IpAddr::V4(host) if !host.is_unspecified() => vec![host],
            _ => adapters::addresses(),
        }
    }

    /// Адреса для кода: сначала внешний, он работает отовсюду.
    fn addresses(&self) -> Vec<String> {
        let Some(port) = self.door.port() else { return Vec::new() };
        let local = self.local_addresses().into_iter().map(|address| format!("http://{address}:{port}"));
        self.tunnel.address().into_iter().chain(local).take(MAX_ADDRESSES).collect()
    }

    fn card(&self) -> ServerCard {
        let name = self.core.snapshot().callsign.clone().unwrap_or_else(computer_name);
        ServerCard { key: *self.settings.server_key(), name, addresses: self.addresses() }
    }

    /// Рассказывает отряду нынешние адреса, если они ещё не такие.
    async fn announce(&self) {
        let Some(game) = self.game().filter(|_| self.is_running()) else { return };
        let card = self.card();
        let link_changed = self.is_link_lost(game.id, &card.addresses);
        {
            let mut work = self.work.lock().unwrap();
            if std::mem::replace(&mut work.link_changed, link_changed) != link_changed {
                self.changes.send_replace(());
            }
            if work.announced == Some(game.id) && work.addresses == card.addresses {
                return;
            }
            work.announced = Some(game.id);
            work.addresses.clone_from(&card.addresses);
            let count = card.addresses.len();
            journal::info(Part::Server, "addresses", "Адреса для телефонов", &[("count", &count), ("oldLinkLost", &link_changed)]);
        }
        let _ = self.core.request(Event::AnnounceServer { code: Code { invite: None, server: Some(card) }.encode() }).await;
        self.changes.send_replace(());
    }

    /// Проверяет, работает ли ссылка, которую отряд уже получил. Пока работает, запоминает нынешнюю.
    fn is_link_lost(&self, game: i64, addresses: &[String]) -> bool {
        // Туннель ещё поднимается и может вернуться на прежний адрес.
        let (Some(first), false) = (addresses.first(), self.tunnel.is_rising()) else { return self.link_changed() };
        let known = self.settings.get().links.remove(&game);
        if known.as_ref().is_some_and(|known| !addresses.contains(known)) {
            return true;
        }
        // Без сети остаётся только адрес самого компьютера, такую ссылку никому не присылают.
        let useful = self.host.is_loopback() || !first.starts_with("http://127.");
        if useful && known.as_ref() != Some(first) {
            self.remember_link(game, first);
        }
        false
    }

    fn remember_link(&self, game: i64, address: &str) {
        self.settings.change(|values| drop(values.links.insert(game, address.to_owned())));
    }
}

/// Больше адресов в код не поместится.
const MAX_ADDRESSES: usize = 4;

fn tidy(text: &str) -> Option<String> {
    let text: String = text.trim().chars().filter(|sign| !sign.is_control()).take(MAX_NAME).collect();
    (!text.is_empty()).then_some(text)
}

/// Компьютер могли перенести в другую сеть, а туннель мог сменить адрес.
async fn watch_addresses(app: Arc<App>) {
    let mut ticks = interval(ADDRESSES_EVERY);
    let mut tunnel = app.tunnel.changes();
    loop {
        tokio::select! {
            _ = ticks.tick() => {}
            _ = tunnel.changed() => {}
        }
        app.announce().await;
    }
}

/// Правила могли поменять и без нас, например в окне самой Windows.
async fn watch_firewall(app: Arc<App>) {
    let mut ticks = interval(FIREWALL_EVERY);
    loop {
        ticks.tick().await;
        app.look_at_firewall().await;
    }
}

/// Срок отряда вышел по времени: серверу больше нечего раздавать.
async fn watch_game(app: Arc<App>) {
    let mut state = app.core.watch();
    while state.changed().await.is_ok() {
        if !app.is_running() || app.game().is_some() {
            continue;
        }
        let _turn = app.turn.lock().await;
        if app.is_running() && app.game().is_none() {
            journal::info(Part::App, "game_over", "Срок отряда вышел", &[]);
            app.stop_now();
            app.wait_for_squad().await;
        }
    }
}

/// Держит у телефонов свежим список подключённых. Ключ меняется вместе с кодом отряда, тогда пишем заново.
async fn send_status(app: Arc<App>) {
    let (mut phones, mut state) = (app.phones.changes(), app.core.watch());
    let mut sent = None;
    loop {
        tokio::select! {
            _ = phones.changed() => {}
            changed = state.changed() => if changed.is_err() { return },
        }
        let news = (app.files_key(), app.phones.players());
        if sent.as_ref() != Some(&news) {
            app.send_letter(&Letter::Status { phones: &news.1 });
            sent = Some(news);
            sleep(STATUS_EVERY).await;
        }
    }
}

/// Держит у телефонов свежим список карт.
async fn send_maps(app: Arc<App>) {
    let (mut maps, mut state) = (app.maps.changes(), app.core.watch());
    let mut sent = (None, Vec::<SharedMap>::new());
    loop {
        tokio::select! {
            _ = maps.changed() => {}
            changed = state.changed() => if changed.is_err() { return },
        }
        let mut news = (app.files_key(), app.maps.shared());
        // Даже если карту вернули на место: кто подключился посередине, видел её на новом.
        let changed = news != sent;
        while changed && timeout(MAPS_SETTLE, maps.changed()).await.is_ok() {
            news = (app.files_key(), app.maps.shared());
        }
        if changed {
            app.send_letter(&Letter::Maps { maps: &news.1 });
            sent = news;
        }
    }
}

/// Настоящая папка программы. При проверках вместо неё задают `MESHMAP_DATA`.
pub fn data_folder() -> PathBuf {
    static FOLDER: OnceLock<PathBuf> = OnceLock::new();
    let find = || {
        let chosen = std::env::var_os("MESHMAP_DATA").map(PathBuf::from);
        chosen.unwrap_or_else(|| PathBuf::from(std::env::var_os("APPDATA").unwrap_or_else(|| ".".into())).join("meshmap"))
    };
    FOLDER.get_or_init(find).clone()
}
