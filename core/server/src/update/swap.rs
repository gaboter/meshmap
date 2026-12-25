use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::Duration;

use crate::journal::{self, Part};

/// С этим словом прежняя программа запускает новую.
pub const UPDATED: &str = "--updated";
/// Негодная программа закрывается сразу после запуска.
const FIRST_STEPS: Duration = Duration::from_secs(1);
const TRIES: u32 = 20;
const PAUSE: Duration = Duration::from_millis(500);

/// Замена работающей программы. Windows не даёт её переписать, зато даёт переименовать.
pub struct Swap {
    program: PathBuf,
    old: PathBuf,
    new: PathBuf,
}

impl Swap {
    pub fn here() -> io::Result<Self> {
        Ok(Self::of(std::env::current_exe()?))
    }

    fn of(program: PathBuf) -> Self {
        Self { old: program.with_extension("old.exe"), new: program.with_extension("new.exe"), program }
    }

    /// Пустит ли Windows в папку программы.
    pub fn probe(&self) -> io::Result<()> {
        File::create(&self.new)?;
        fs::remove_file(&self.new)
    }

    /// Ставит `draft` на место программы. При любой неудаче на месте остаётся прежняя.
    pub fn replace(&self, draft: &Path) -> io::Result<()> {
        // Данные могут лежать на другом диске, а переименовать можно только в пределах одного.
        let placed = fs::copy(draft, &self.new).and_then(|_| fs::rename(&self.program, &self.old)).and_then(|()| {
            fs::rename(&self.new, &self.program).inspect_err(|_| {
                let _ = fs::rename(&self.old, &self.program);
            })
        });
        if placed.is_err() {
            let _ = fs::remove_file(&self.new);
        }
        placed
    }

    /// Возвращает прежнюю программу на место.
    pub fn roll_back(&self) -> io::Result<()> {
        fs::rename(&self.old, &self.program)
    }

    /// Запускает новую программу. Она получает адрес страницы и ждёт, пока эта не закроется.
    pub async fn launch(&self, address: &str) -> io::Result<()> {
        let quiet = std::env::args().filter(|argument| argument == "--no-browser");
        let mut command = Command::new(&self.program);
        command.arg(UPDATED).args(quiet).stdin(Stdio::piped()).stdout(Stdio::null()).stderr(Stdio::null());
        let mut next = command.spawn()?;
        let mut pipe = next.stdin.take().expect("канал только что заказали");
        pipe.write_all(address.as_bytes())?;
        tokio::time::sleep(FIRST_STEPS).await;
        if let Some(status) = next.try_wait()? {
            return Err(io::Error::other(format!("новая программа сразу закрылась, {status}")));
        }
        // Канал закроет сама Windows, когда нашей программы не станет. Этого новая и ждёт.
        std::mem::forget(pipe);
        Ok(())
    }

    /// Файл прежней программы освобождается не сразу после её закрытия.
    pub fn clean_up(self) {
        if !self.old.exists() {
            return;
        }
        std::thread::spawn(move || {
            for _ in 0..TRIES {
                if fs::remove_file(&self.old).is_ok() {
                    return;
                }
                std::thread::sleep(PAUSE);
            }
            journal::warn(Part::App, "old_version_stays", "Прежняя версия не удалилась", &[]);
        });
    }
}

/// Ждёт, пока прежняя программа закроется, и возвращает адрес её страницы.
pub fn wait_for_previous() -> Option<String> {
    let mut address = String::new();
    io::stdin().read_to_string(&mut address).ok()?;
    Some(address)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Папка с «программой» и скачанным файлом.
    fn prepare(name: &str) -> (PathBuf, Swap, PathBuf) {
        let folder = std::env::temp_dir().join(format!("meshmap-swap-{name}-{}", std::process::id()));
        fs::create_dir_all(&folder).unwrap();
        let (swap, draft) = (Swap::of(folder.join("meshmap.exe")), folder.join("draft"));
        fs::write(&swap.program, "прежняя").unwrap();
        fs::write(&draft, "новая").unwrap();
        (folder, swap, draft)
    }

    fn text(path: &Path) -> String {
        fs::read_to_string(path).unwrap()
    }

    #[test]
    fn new_program_takes_the_place_and_can_give_it_back() {
        let (folder, swap, draft) = prepare("place");
        swap.probe().unwrap();
        // Остаток прошлого обновления не мешает.
        fs::write(&swap.old, "совсем старая").unwrap();
        swap.replace(&draft).unwrap();
        assert_eq!((text(&swap.program), text(&folder.join("meshmap.old.exe"))), ("новая".into(), "прежняя".into()));

        swap.roll_back().unwrap();
        assert_eq!(text(&swap.program), "прежняя");
        assert!(!swap.old.exists() && !swap.new.exists());
        fs::remove_dir_all(folder).unwrap();
    }

    #[test]
    fn failed_swap_leaves_the_program_in_place() {
        let (folder, swap, draft) = prepare("failed");
        assert!(swap.replace(&folder.join("нет такого")).is_err());
        assert_eq!(text(&swap.program), "прежняя");

        // Прежнюю некуда отодвинуть: на её месте папка.
        fs::create_dir_all(swap.old.join("занято")).unwrap();
        assert!(swap.replace(&draft).is_err());
        assert_eq!(text(&swap.program), "прежняя");
        assert!(!swap.new.exists());
        fs::remove_dir_all(folder).unwrap();
    }

    #[tokio::test]
    async fn program_that_does_not_start_is_reported() {
        let (folder, swap, draft) = prepare("launch");
        swap.replace(&draft).unwrap();
        assert!(swap.launch("адрес").await.is_err());
        swap.roll_back().unwrap();
        assert_eq!(text(&swap.program), "прежняя");
        fs::remove_dir_all(folder).unwrap();
    }
}
