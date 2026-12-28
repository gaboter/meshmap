//! Отряд телефонов без экрана: подключается к серверу по ссылке, ходит, ранится и выздоравливает.
//!
//! ```text
//! cargo run -p meshmap-server --example phone -- "<ссылка>" [телефонов] [из них только по Bluetooth] [широта,долгота] [напоказ]
//! ```
//! Все разного цвета. Слово «напоказ» выключает случайности: второй ранен, третий мёртв, у четвёртого место
//! устаревает, у пятого не видно направления, у шестого и то и другое.
//! Первый телефон ещё и качает карты сервера: каждую новую целиком и со второй части, будто связь оборвалась.
//! Ссылку копируют на странице, кнопка «Скопировать ссылку». Для ссылки без отряда («Отряд уже есть»)
//! симулятор сам создаёт отряд и передаёт его компьютеру.

#[path = "../tests/support/phone.rs"]
mod phone;

use std::collections::{BTreeMap, BTreeSet};
use std::time::Duration;

use meshmap_crypto::{random_bytes, Code};
use meshmap_engine::{Event, MarkerType, PaintType};
use meshmap_server::seal::{Seal, PART_BYTES};
use phone::{exchange, pair, Phone};
use serde_json::Value;
use sha2::{Digest, Sha256};

const NAMES: [&str; 12] = ["Док", "Ворон", "Бор", "Кедр", "Шум", "Лис", "Север", "Гром", "Тень", "Сокол", "Гранит", "Рысь"];
/// Выдуманное место у озера в Карелии.
const PLACE: (f64, f64) = (61.52, 30.20);
const STEP: Duration = Duration::from_secs(1);
const METERS_IN_DEGREE: f64 = 111_320.0;
const ALIVE: u16 = 0;
const WOUNDED: u16 = 1;
const DEAD: u16 = 2;
/// Состояние, которое эти бойцы завели сами.
const REST: u16 = 3;

struct Walker {
    phone: Phone,
    lat: f64,
    lon: f64,
    heading: f64,
    vitals: u16,
    /// Через чей телефон видно серверу. `None`: подключён сам.
    through: Option<usize>,
    habit: Habit,
}

/// Как ведёт себя телефон.
#[derive(Clone, Copy, PartialEq)]
enum Habit {
    /// Ходит, и с ним что-нибудь случается.
    Lively,
    /// Ходит, но ничего не случается.
    Calm,
    /// Ходит, а куда смотрит, неизвестно.
    Aimless,
    /// Отметился один раз и больше места не присылает.
    Silent { aimless: bool },
}

#[tokio::main]
async fn main() {
    let mut arguments = std::env::args().skip(1);
    let link = arguments.next().expect("первым нужна ссылка со страницы сервера");
    let count: usize = arguments.next().map_or(1, |count| count.parse().expect("сколько телефонов"));
    let hidden: usize = arguments.next().map_or(0, |count| count.parse().expect("сколько из них по Bluetooth"));
    let place = arguments.next().map_or(PLACE, |place| {
        let (lat, lon) = place.split_once(',').expect("широта,долгота");
        (lat.trim().parse().unwrap(), lon.trim().parse().unwrap())
    });
    let on_show = arguments.next().is_some();
    let direct = count.saturating_sub(hidden).max(1);

    let link = hand_over_if_needed(link).await;
    let mut squad: Vec<Walker> = (0..count).map(|number| Walker::new(number, place, (number >= direct).then(|| number % direct))).collect();
    for (number, walker) in squad.iter_mut().enumerate() {
        walker.phone.event(Event::SetColor { color: PaintType::Ready { number: (number % 10) as u8 } });
        let paint = PaintType::Own { rgb: 0x7A_5C_FF };
        walker.phone.event(Event::PutButton { id: None, title: "Отдых".into(), sign: 3, paint });
        walker.phone.event(Event::JoinSquad { code: link.clone() });
        if on_show {
            walker.pose(number);
        }
    }
    for number in direct..count {
        let (near, far) = squad.split_at_mut(number);
        pair(&mut near[number % direct].phone, &mut far[0].phone, number as u32);
    }

    let mut maps = MapWatch::default();
    println!("Телефонов: {count}, из них по Bluetooth: {}. Остановить: Ctrl+C.", count - direct);
    loop {
        for number in 0..squad.len() {
            squad[number].step().await;
            if let Some(through) = squad[number].through {
                let (near, far) = squad.split_at_mut(number);
                exchange(&mut near[through].phone, &mut far[0].phone, number as u32);
            }
        }
        maps.look(&squad[0].phone).await;
        // Все телефоны вместе укладываются в одну секунду.
        let share = STEP / squad.len() as u32;
        for walker in &mut squad {
            if walker.phone.is_connected() { walker.phone.talk(share).await } else { tokio::time::sleep(share).await }
        }
    }
}

/// Что телефон уже знает о картах сервера.
#[derive(Default)]
struct MapWatch {
    seen: Vec<Value>,
    downloaded: BTreeSet<String>,
}

impl MapWatch {
    async fn look(&mut self, phone: &Phone) {
        if self.seen == phone.maps() {
            return;
        }
        self.seen = phone.maps().to_vec();
        println!("Карт на сервере: {}", self.seen.len());
        for map in &self.seen {
            let id = map["id"].as_str().unwrap();
            println!("  {} {}, {} байт, прозрачность {}, место {}", &id[..8], map["name"], map["bytes"], map["opacity"], map["place"]);
            if self.downloaded.insert(id.to_owned()) {
                println!("    {}", check_download(phone, id).await);
            }
        }
    }
}

async fn check_download(phone: &Phone, id: &str) -> &'static str {
    let Some(whole) = phone.download(id, 0).await else { return "не скачалась" };
    if Sha256::digest(&whole).iter().map(|byte| format!("{byte:02x}")).collect::<String>() != id {
        return "скачалась, но отпечаток другой";
    }
    let Some(rest) = whole.get(PART_BYTES..).filter(|rest| !rest.is_empty()) else { return "скачалась, отпечаток верный, часть одна" };
    match phone.download(id, 1).await {
        Some(again) if again == rest => "скачалась, отпечаток верный, со второй части тоже",
        _ => "скачалась, но со второй части не продолжилась",
    }
}

impl Walker {
    fn new(number: usize, place: (f64, f64), through: Option<usize>) -> Self {
        let name = NAMES.get(number).map_or_else(|| format!("Боец {}", number + 1), |name| (*name).to_owned());
        let away = |span: f64| (random() - 0.5) * span / METERS_IN_DEGREE;
        let (lat, lon) = (place.0 + away(1500.0), place.1 + away(3000.0));
        Self { phone: Phone::new(&name), lat, lon, heading: random() * 360.0, vitals: ALIVE, through, habit: Habit::Lively }
    }

    /// Показывает один из возможных знаков.
    fn pose(&mut self, number: usize) {
        (self.vitals, self.habit) = match number {
            1 => (WOUNDED, Habit::Calm),
            2 => (DEAD, Habit::Calm),
            3 => (ALIVE, Habit::Silent { aimless: false }),
            4 => (ALIVE, Habit::Aimless),
            5 => (ALIVE, Habit::Silent { aimless: true }),
            6 => (REST, Habit::Calm),
            _ => (ALIVE, Habit::Calm),
        };
        self.phone.event(Event::SetVitals { vitals: self.vitals });
        if let Habit::Silent { aimless } = self.habit {
            self.phone.walk(self.lat, self.lon, (!aimless).then_some(self.heading));
        }
    }

    async fn step(&mut self) {
        if self.through.is_none() && !self.phone.is_connected() {
            self.phone.connect().await;
        }
        if let Habit::Silent { .. } = self.habit {
            return;
        }
        self.heading = (self.heading + (random() - 0.5) * 30.0).rem_euclid(360.0);
        let meters = if self.vitals == DEAD { 0.0 } else { 1.4 };
        let (sin, cos) = self.heading.to_radians().sin_cos();
        self.lat += meters * cos / METERS_IN_DEGREE;
        self.lon += meters * sin / (METERS_IN_DEGREE * self.lat.to_radians().cos());
        self.phone.walk(self.lat, self.lon, (self.habit != Habit::Aimless).then_some(self.heading));
        if self.habit != Habit::Lively {
            return;
        }
        // В среднем раз в две минуты что-нибудь случается.
        if random() < 1.0 / 120.0 {
            self.vitals = match self.vitals {
                ALIVE => WOUNDED,
                WOUNDED if random() < 0.5 => DEAD,
                _ => ALIVE,
            };
            self.phone.event(Event::SetVitals { vitals: self.vitals });
        }
        if random() < 1.0 / 600.0 {
            let kinds = [MarkerType::Infantry, MarkerType::Vehicle, MarkerType::Danger, MarkerType::Rally, MarkerType::Medic];
            let kind = kinds[(random() * kinds.len() as f64) as usize % kinds.len()];
            self.phone.event(Event::PlaceMarker { lat: self.lat + 0.001, lon: self.lon, kind, lifetime_secs: 900 });
        }
    }
}

/// Компьютер ещё без отряда: создаём отряд сами и передаём, как это делает телефон.
async fn hand_over_if_needed(link: String) -> String {
    let code = Code::decode(&link).expect("это не ссылка meshmap");
    if code.invite.is_some() {
        return link;
    }
    let server = code.server.expect("в ссылке нет сервера");
    let mut founder = Phone::new("Капитан");
    founder.event(Event::CreateSquad { name: "Полигон".into(), duration_secs: 86_400 });
    let squad = founder.game().code;
    let sealed = Seal::new(&server.key).close(squad.as_bytes());
    let answer = reqwest::Client::new().post(format!("{}/join", server.addresses[0])).body(sealed).send().await;
    let answers = BTreeMap::from([(204, "Компьютер принял отряд."), (409, "У компьютера уже другой отряд.")]);
    let status = answer.expect("компьютер не ответил").status().as_u16();
    println!("{}", answers.get(&status).copied().unwrap_or("Компьютер отказался."));
    Code { invite: Code::decode(&squad).unwrap().invite, server: Some(server) }.encode()
}

fn random() -> f64 {
    f64::from(u32::from_le_bytes(random_bytes())) / f64::from(u32::MAX)
}
