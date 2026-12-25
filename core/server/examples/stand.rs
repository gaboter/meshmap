//! Проверочный сервер для настоящего телефона. В сеть ничего не открывает: слушает только 127.0.0.1,
//! поэтому порт телефонов на телефон пробрасывают по кабелю.
//!
//! ```text
//! cargo run -p meshmap-server --example stand -- <папка>
//! adb reverse tcp:47950 tcp:47950
//! ```
//! В папке появляются `link.txt` (ссылка для телефона), `page.txt` (адрес страницы) и `pid.txt`.
//! Отряд называется «Проверка» и остаётся тем же, пока папка цела.

use std::net::{IpAddr, Ipv4Addr};
use std::path::PathBuf;

use meshmap_server::app::{App, Config, Failure, Ports};
use meshmap_server::{journal, page};

const PORTS: Ports = Ports { page: 47900, phones: 47950 };

#[tokio::main]
async fn main() -> Result<(), Failure> {
    let folder = PathBuf::from(std::env::args().nth(1).expect("нужна папка для данных"));
    std::fs::create_dir_all(&folder)?;
    journal::open(&folder.join("logs"));
    journal::catch_panics();

    let config = Config { folder: folder.clone(), host: IpAddr::V4(Ipv4Addr::LOCALHOST), ports: PORTS, autostart: false };
    let app = App::start(config).await?;
    if app.game().is_none() {
        app.create_squad("Проверка", "Проверочный").await.map_err(|problem| problem.0)?;
    } else if !app.is_running() {
        app.start_server().await.map_err(|problem| problem.0)?;
    }
    let port = app.door.port().ok_or("сервер не запустился")?;
    if port != PORTS.phones {
        return Err(format!("порт {} занят, возможно, проверка уже идёт", PORTS.phones).into());
    }
    std::fs::write(folder.join("page.txt"), page::serve(app.clone()).await?)?;
    std::fs::write(folder.join("link.txt"), app.link().ok_or("ссылки нет")?)?;
    std::fs::write(folder.join("pid.txt"), std::process::id().to_string())?;
    println!("Готово, порт телефонов {port}. Ссылка в {}.", folder.join("link.txt").display());

    // Дальше всё делает сервер. Останавливают его Ctrl+C или по номеру из `pid.txt`.
    std::future::pending().await
}
