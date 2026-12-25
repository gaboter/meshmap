use std::sync::mpsc::{channel, Sender};
use std::thread;

use windows_sys::Win32::System::Power::{SetThreadExecutionState, ES_CONTINUOUS, ES_SYSTEM_REQUIRED};

/// Пока существует, компьютер не засыпает сам. Экран гаснет как обычно.
///
/// Просьба действует, пока жив поток, который её подал, поэтому поток свой.
pub struct Awake(#[allow(dead_code)] Sender<()>);

impl Awake {
    pub fn keep() -> Self {
        let (release, released) = channel::<()>();
        thread::spawn(move || {
            // SAFETY: функция меняет только состояние этого потока.
            unsafe { SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED) };
            // Вернётся с ошибкой, когда `Awake` исчезнет.
            let _ = released.recv();
            // SAFETY: то же.
            unsafe { SetThreadExecutionState(ES_CONTINUOUS) };
        });
        Self(release)
    }
}
