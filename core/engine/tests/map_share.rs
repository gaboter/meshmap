//! Передача карты отряду по Bluetooth.

mod support;

use std::fs;
use std::path::PathBuf;

use meshmap_engine::{Event, MapPlace, OfferSnapshot, OfferState, Refusal, VitalsType};

use support::{Net, PACKET_MS};

/// Папка одного теста. Удаляется вместе с ним.
struct Folder(PathBuf);

impl Folder {
    fn new(name: &str) -> Self {
        let path = std::env::temp_dir().join(format!("meshmap-{name}-{}", std::process::id()));
        fs::create_dir_all(&path).unwrap();
        Self(path)
    }

    fn file(&self, name: &str) -> PathBuf {
        self.0.join(name)
    }
}

impl Drop for Folder {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn picture(bytes: usize) -> Vec<u8> {
    (0..bytes).map(|at| (at * 31 + at / 251) as u8).collect()
}

impl Net {
    fn share(&mut self, phone: usize, folder: &Folder, map: &[u8]) {
        let path = folder.file("source.kmz");
        fs::write(&path, map).unwrap();
        self.offer(phone, &path);
    }

    fn offer(&mut self, phone: usize, path: &std::path::Path) {
        let place = Some(MapPlace { scale: 1.5, turn: 30.0, dx: 0.1, dy: -0.2 });
        let path = path.to_str().unwrap().to_owned();
        self.send(phone, Event::ShareMap { path, name: "Полигон.kmz".into(), place, opacity: 0.6 });
    }

    fn offers(&self, phone: usize) -> Vec<OfferSnapshot> {
        self.game(phone).offers
    }

    fn only_offer(&self, phone: usize) -> OfferSnapshot {
        let mut offers = self.offers(phone);
        assert_eq!(offers.len(), 1, "телефон {phone}");
        offers.remove(0)
    }

    fn accept(&mut self, phone: usize, folder: &Folder) -> PathBuf {
        let into = folder.file(&format!("{phone}.part"));
        let map = self.only_offer(phone).map;
        self.send(phone, Event::AcceptMap { map, into: into.to_str().unwrap().into() });
        into
    }

    fn decline(&mut self, phone: usize) {
        let map = self.only_offer(phone).map;
        self.send(phone, Event::DeclineMap { map });
    }

    fn run_until(&mut self, limit: u32, done: impl Fn(&Net) -> bool) -> u32 {
        for second in 0..limit {
            if done(self) {
                return second;
            }
            self.run(1);
        }
        panic!("не дождались за {limit} секунд");
    }
}

#[test]
fn map_goes_through_a_phone_that_declined_it() {
    let folder = Folder::new("chain");
    let mut net = Net::new(&[0.0, 80.0, 160.0], 100.0, 5);
    net.run(40);
    let map = picture(150_001);
    net.share(0, &folder, &map);
    net.run_until(30, |net| net.offers(1).len() == 1 && net.offers(2).len() == 1);
    assert!(net.offers(0).is_empty(), "своё предложение автору не показываем");
    let offer = net.only_offer(2);
    assert_eq!((offer.name.as_str(), offer.bytes, offer.author), ("Полигон.kmz", 150_001, net.game(0).me));
    assert_eq!(offer.place, Some(MapPlace { scale: 1.5, turn: 30.0, dx: 0.1, dy: -0.2 }));
    assert_eq!((offer.opacity, offer.state), (0.6, OfferState::Offered));

    net.decline(1);
    let into = net.accept(2, &folder);
    net.run_until(300, |net| net.only_offer(2).progress > 0.3);
    net.phones[2].x = 5_000.0;
    net.run(60);
    let paused = net.only_offer(2);
    assert_eq!(paused.state, OfferState::Loading);
    net.phones[2].x = 160.0;
    net.run_until(60, |net| net.only_offer(2).progress > paused.progress);
    net.run_until(600, |net| net.only_offer(2).state == OfferState::Done);
    assert_eq!(fs::read(&into).unwrap(), map);

    assert!(net.offers(1).is_empty());
    assert!(!folder.file("1.part").exists(), "промежуточный телефон карту не хранит");
    net.decline(2);
    assert!(net.offers(2).is_empty() && into.exists(), "готовый файл принадлежит приложению");
}

#[test]
fn declined_map_does_not_come_back() {
    let folder = Folder::new("decline");
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    net.share(0, &folder, &picture(400_000));
    net.run(5);
    let into = net.accept(1, &folder);
    net.run_until(60, |net| net.only_offer(1).progress > 0.1);
    assert!(into.exists());
    net.decline(1);
    assert!(!into.exists(), "недокачанное удаляется");

    net.offer(0, &folder.file("source.kmz"));
    net.phones[1].x = 5_000.0;
    net.run(30);
    net.phones[1].x = 50.0;
    net.run(60);
    assert!(net.offers(1).is_empty());
}

#[test]
fn download_continues_when_the_author_returns() {
    let folder = Folder::new("return");
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    let map = picture(2_000_000);
    net.share(0, &folder, &map);
    net.run(5);
    let into = net.accept(1, &folder);
    net.run_until(60, |net| net.only_offer(1).progress > 0.1);
    net.phones[0].x = 5_000.0;
    let waited = net.run_until(300, |net| net.only_offer(1).state == OfferState::Failed);
    assert!(waited >= 170, "сдались через {waited} с");
    let progress = net.only_offer(1).progress;
    assert!(progress > 0.1);

    net.run(15 * 60);
    net.phones[0].x = 0.0;
    net.run(40);
    assert_eq!(net.accept(1, &folder), into);
    assert!(net.only_offer(1).progress >= progress, "начали заново");
    net.run_until(300, |net| net.only_offer(1).state == OfferState::Done);
    assert_eq!(fs::read(into).unwrap(), map);
}

#[test]
fn newcomer_hears_only_a_fresh_offer() {
    let folder = Folder::new("fresh");
    let mut net = Net::new(&[0.0, 5_000.0, 9_000.0], 100.0, 0);
    net.run(5);
    net.share(0, &folder, &picture(10_000));
    net.phones[1].x = 50.0;
    net.run(60);
    assert_eq!(net.offers(1).len(), 1);
    net.run(15 * 60);
    net.phones[2].x = 20.0;
    net.run(60);
    assert_eq!(net.game(2).players.len(), 3);
    assert!(net.offers(2).is_empty());
    assert_eq!(net.offers(1).len(), 1, "у того, кто видел, предложение остаётся");
}

#[test]
fn spoiled_parts_are_not_accepted() {
    let folder = Folder::new("spoiled");
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    let map = picture(50_000);
    net.share(0, &folder, &map);
    net.run(5);
    let into = net.accept(1, &folder);
    net.tampering = true;
    net.run(60);
    assert_eq!(net.only_offer(1).progress, 0.0);
    net.tampering = false;
    net.run_until(120, |net| net.only_offer(1).state == OfferState::Done);
    assert_eq!(fs::read(into).unwrap(), map);
}

#[test]
fn whole_crowd_gets_the_map() {
    let folder = Folder::new("crowd");
    let positions: Vec<f64> = (0..12).map(|n| f64::from(n) * 25.0).collect();
    let mut net = Net::new(&positions, 100.0, 3);
    net.run(120);
    let map = picture(60_000);
    net.share(0, &folder, &map);
    net.run_until(60, |net| (1..12).all(|phone| net.offers(phone).len() == 1));
    let files: Vec<PathBuf> = (1..12).map(|phone| net.accept(phone, &folder)).collect();
    net.run_until(600, |net| (1..12).all(|phone| net.only_offer(phone).state == OfferState::Done));
    assert!(files.iter().all(|file| fs::read(file).unwrap() == map));
}

#[test]
fn code_change_does_not_stop_the_download() {
    let folder = Folder::new("code");
    let mut net = Net::new(&[0.0, 50.0], 100.0, 0);
    net.run(20);
    let map = picture(1_000_000);
    net.share(0, &folder, &map);
    net.run(5);
    let into = net.accept(1, &folder);
    net.run_until(60, |net| net.only_offer(1).progress > 0.1);
    let code = net.game(0).code;
    net.send(0, Event::ChangeCode { remove: None });
    net.run_until(300, |net| net.only_offer(1).state == OfferState::Done);
    assert!(net.game(1).code != code);
    assert_eq!(fs::read(into).unwrap(), map);
}

#[test]
fn map_does_not_travel_through_the_server() {
    let folder = Folder::new("server");
    let mut net = Net::new(&[0.0, 5_000.0], 100.0, 0);
    let computer = net.add_computer();
    net.plug_in(0, computer);
    net.plug_in(1, computer);
    net.run(20);
    net.share(0, &folder, &picture(10_000));
    net.run(60);
    assert_eq!(net.game(1).players.len(), 3);
    assert!(net.offers(1).is_empty() && net.offers(computer).is_empty());
}

#[test]
fn unsuitable_file_is_refused() {
    let folder = Folder::new("refuse");
    let mut net = Net::new(&[0.0], 100.0, 0);
    let mut share = |path: PathBuf| {
        let (path, now) = (path.to_str().unwrap().to_owned(), net.now());
        let event = Event::ShareMap { path, name: "a.kmz".into(), place: None, opacity: 1.0 };
        net.phones[0].engine.dispatch(event, now).unwrap().refusal
    };
    let huge = folder.file("huge");
    fs::File::create(&huge).unwrap().set_len(20 * 1024 * 1024 + 1).unwrap();
    assert_eq!(share(huge), Some(Refusal::MapTooBig));
    fs::write(folder.file("empty"), []).unwrap();
    assert_eq!(share(folder.file("empty")), Some(Refusal::MapUnreadable));
    assert_eq!(share(folder.file("нет такого")), Some(Refusal::MapUnreadable));
}

/// Радио отдаёт около 10 КБ/с. Карта должна занять его почти целиком, но новости ждать её не должны.
#[test]
fn news_overtakes_the_map_on_a_slow_radio() {
    let folder = Folder::new("speed");
    for (positions, share_of_radio) in [(&[0.0, 80.0][..], 0.75), (&[0.0, 80.0, 160.0][..], 0.6)] {
        let last = positions.len() - 1;
        let mut net = Net::new(positions, 100.0, 0);
        net.run_slowly(40);
        let map = picture(400_000);
        net.share(0, &folder, &map);
        net.run_slowly(10);
        let into = net.accept(last, &folder);
        net.longest_queue = 0;

        let (started, mut slowest) = (net.clock_ms, 0);
        let mut vitals = [VitalsType::Wounded, VitalsType::Alive].into_iter().cycle();
        while net.only_offer(last).state != OfferState::Done {
            let news = vitals.next().unwrap();
            net.send(0, Event::SetVitals { vitals: news });
            let sent = net.clock_ms;
            while net.seen_by(last, 0).vitals != news {
                net.crawl();
            }
            slowest = slowest.max(net.clock_ms - sent);
            (0..40).for_each(|_| net.crawl());
            assert!(net.clock_ms - started < 300_000, "слишком медленно");
        }
        let speed = map.len() as f64 / (net.clock_ms - started) as f64;
        let radio = 512.0 / PACKET_MS as f64;
        println!("соседей по дороге {last}: {speed:.1} из {radio:.1} КБ/с, новость дошла за {slowest} мс, очередь {}", net.longest_queue);
        assert_eq!(fs::read(into).unwrap(), map);
        assert!(speed > radio * share_of_radio, "{speed:.1} КБ/с");
        assert!(slowest <= 1_000 * last as u64, "новость ждала {slowest} мс");
        assert!(net.longest_queue < 64, "очередь Bluetooth выросла до {}", net.longest_queue);
    }
}
