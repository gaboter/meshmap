//! Подставной xTunnel: те же команды и тот же вывод, но наружу ничего не открывает.
//!
//! Включается переменной `MESHMAP_XTUNNEL` с путём к этой программе. Ключ со словом `bad` не подходит,
//! ключ со словом `flaky` даёт туннель, который падает через десять секунд.

use std::io::{copy, Write};
use std::net::{Shutdown, TcpListener, TcpStream};
use std::process::ExitCode;
use std::thread;
use std::time::Duration;

fn main() -> ExitCode {
    let arguments: Vec<String> = std::env::args().skip(1).collect();
    let words: Vec<&str> = arguments.iter().map(String::as_str).collect();
    let flaky = std::env::temp_dir().join("meshmap-fake-xtunnel-flaky");
    match words[..] {
        ["register", key] if key.contains("bad") => {
            eprintln!("License {key} is bound to another device");
            ExitCode::FAILURE
        }
        ["register", key] => {
            let _ = if key.contains("flaky") { std::fs::write(&flaky, "") } else { std::fs::remove_file(&flaky) };
            println!("Registration successful! Key: {key}");
            ExitCode::SUCCESS
        }
        ["http", port, "--output-mode", "plain"] => {
            let port: u16 = port.parse().expect("порт");
            let entrance = TcpListener::bind("127.0.0.1:0").unwrap();
            eprintln!("Connecting to the fake cloud...");
            println!("http://{}", entrance.local_addr().unwrap());
            std::io::stdout().flush().unwrap();
            if flaky.exists() {
                thread::spawn(|| {
                    thread::sleep(Duration::from_secs(10));
                    eprintln!("Connection lost");
                    std::process::exit(1);
                });
            }
            for guest in entrance.incoming().flatten() {
                thread::spawn(move || pass(guest, port));
            }
            ExitCode::SUCCESS
        }
        _ => ExitCode::FAILURE,
    }
}

/// Пересылает байты в обе стороны, пока кто-то не уйдёт.
fn pass(guest: TcpStream, port: u16) {
    let Ok(server) = TcpStream::connect(("127.0.0.1", port)) else { return };
    let (Ok(mut from_guest), Ok(mut from_server)) = (guest.try_clone(), server.try_clone()) else { return };
    let (mut to_guest, mut to_server) = (guest, server);
    let back = thread::spawn(move || {
        let _ = copy(&mut from_server, &mut to_guest);
        let _ = to_guest.shutdown(Shutdown::Both);
    });
    let _ = copy(&mut from_guest, &mut to_server);
    let _ = to_server.shutdown(Shutdown::Both);
    let _ = back.join();
}
