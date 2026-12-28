#![windows_subsystem = "windows"]

use std::hash::{DefaultHasher, Hash, Hasher};
use std::net::{IpAddr, Ipv4Addr};
use std::process::ExitCode;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use meshmap_server::app::{data_folder, App, Config, Failure, Ports, Reach};
use meshmap_server::journal::{self, Part};
use meshmap_server::page;
use meshmap_server::system::firewall;
use meshmap_server::system::tray::{self, Status, Tray, TrayHandle, Wish};
use meshmap_server::update;
use tokio::sync::mpsc::{unbounded_channel, UnboundedReceiver};
use tokio::time::interval;

/// Начатое дописывается, но программа закроется в любом случае.
const FAREWELL: Duration = Duration::from_secs(3);

fn main() -> ExitCode {
    // Копия с правами администратора: добавляет правило брандмауэра и сразу уходит.
    let mut arguments = std::env::args().skip(1);
    if arguments.next().as_deref() == Some(firewall::ALLOW) {
        let port = arguments.next().and_then(|port| port.parse().ok());
        return if port.is_some_and(|port| firewall::allow(port).is_ok()) { ExitCode::SUCCESS } else { ExitCode::FAILURE };
    }
    let autostart = std::env::args().any(|argument| argument == "--autostart");
    // Для проверок: адрес страницы печатается, а браузер не открывается.
    let quiet = std::env::args().any(|argument| argument == "--no-browser");

    // Прежняя версия запустила эту и сейчас закрывается. Дальше всё как при обычном запуске, только страница та же.
    let page_before = std::env::args().any(|argument| argument == update::UPDATED).then(update::wait_for_previous).flatten();

    let folder = data_folder();
    let mut hasher = DefaultHasher::new();
    folder.hash(&mut hasher);
    let id = format!("meshmap-{:016x}", hasher.finish());
    if tray::wake_running(&id) {
        return ExitCode::SUCCESS;
    }

    journal::open(&folder.join("logs"));
    journal::catch_panics();
    update::clean_up(&folder);
    let version = env!("CARGO_PKG_VERSION");
    let system = format!("{} {}", std::env::consts::OS, std::env::consts::ARCH);
    journal::info(Part::App, "start", "Программа запущена", &[("version", &version), ("system", &system), ("autostart", &autostart)]);

    let (wishes, wished) = unbounded_channel();
    let tray = Tray::new(&id, wishes);
    let handle = tray.handle();
    let runtime = tokio::runtime::Builder::new_multi_thread().enable_all().build().expect("Windows не дала создать потоки");
    let host = std::env::var("MESHMAP_HOST").ok().and_then(|host| host.parse().ok()).unwrap_or(IpAddr::V4(Ipv4Addr::UNSPECIFIED));
    let started = runtime.block_on(async {
        let app = App::start(Config { folder, host, ports: ports(), autostart }).await?;
        let address = match &page_before {
            Some(address) => page::serve_again(app.clone(), address).await?,
            None => page::serve(app.clone()).await?,
        };
        Ok::<_, Failure>((app, address))
    });
    let (app, address) = match started {
        Ok(started) => started,
        Err(error) => {
            journal::error(Part::App, "start_failed", "Программа не запустилась", &[("why", &error)]);
            tray::complain(&format!("meshmap не запустился.\n\n{error}"));
            return ExitCode::FAILURE;
        }
    };
    if quiet {
        println!("{address}");
    } else if !autostart && page_before.as_ref() != Some(&address) {
        tray::open_in_browser(&address);
    }
    runtime.spawn(show_status(app.clone(), handle));
    runtime.spawn(make_way(app.clone(), handle));
    runtime.spawn(obey(app, wished, handle, address));
    tray.run();

    runtime.shutdown_timeout(FAREWELL);
    journal::info(Part::App, "stop", "Программа закрыта", &[]);
    ExitCode::SUCCESS
}

/// Проверочный запуск живёт на других портах, чтобы его не спутали с настоящим: `MESHMAP_PORTS=47900,47950`.
fn ports() -> Ports {
    let chosen = std::env::var("MESHMAP_PORTS").ok();
    let chosen = chosen.as_deref().and_then(|ports| ports.split_once(',')).and_then(|(page, phones)| Some((page.parse().ok()?, phones.parse().ok()?)));
    chosen.map_or_else(Ports::default, |(page, phones)| Ports { page, phones })
}

/// Выполняет то, что выбрали в меню у часов.
async fn obey(app: Arc<App>, mut wishes: UnboundedReceiver<Wish>, tray: TrayHandle, address: String) {
    let asking = Arc::new(Mutex::new(()));
    while let Some(wish) = wishes.recv().await {
        match wish {
            Wish::OpenPage => tray::open_in_browser(&address),
            Wish::CopyLink => {
                if let Some(link) = app.link() {
                    tray::copy(&link);
                    app.link_seen();
                }
            }
            Wish::StopServer | Wish::Quit => {
                let (app, asking) = (app.clone(), asking.clone());
                tokio::spawn(async move {
                    if app.is_running() && !tokio::task::spawn_blocking(move || agreed(&asking)).await.unwrap_or(false) {
                        return;
                    }
                    app.stop_server().await;
                    if wish == Wish::Quit {
                        tray.quit();
                    }
                });
            }
        }
    }
}

/// Новая версия уже запущена и ждёт, пока эта закроется.
async fn make_way(app: Arc<App>, tray: TrayHandle) {
    app.update.replaced().await;
    app.make_way().await;
    tray.quit();
}

/// Второй такой же вопрос поверх первого не нужен.
fn agreed(asking: &Mutex<()>) -> bool {
    asking.try_lock().is_ok_and(|_asking| tray::ask_to_stop())
}

async fn show_status(app: Arc<App>, tray: TrayHandle) {
    let mut ticks = interval(Duration::from_secs(1));
    loop {
        ticks.tick().await;
        tray.show(Status { running: app.is_running(), phones: app.phones.players().len(), link: app.link().filter(|_| app.reach() != Reach::OnlyHere) });
    }
}
