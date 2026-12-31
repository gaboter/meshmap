//! Граница с Kotlin. Шесть функций, данные идут строками JSON.

use std::path::Path;
use std::sync::Mutex;

use meshmap_engine::{Engine, Now};

#[cfg(any(target_vendor = "apple", test))]
mod apple;
#[cfg(not(target_vendor = "apple"))]
mod java;

type Failure = Box<dyn std::error::Error>;

/// Открытое ядро. Приложение держит на него указатель.
struct Core(Mutex<Engine>);

impl Core {
    fn open(path: &str) -> Result<i64, Failure> {
        let core = Core(Mutex::new(Engine::open(Path::new(path))?));
        Ok(Box::into_raw(Box::new(core)) as i64)
    }

    /// # Safety
    /// `handle` получен из `open` и ещё не закрыт.
    unsafe fn at<'a>(handle: i64) -> &'a Core {
        &*(handle as *const Core)
    }

    /// # Safety
    /// `handle` получен из `open`, после этого вызова он недействителен.
    unsafe fn close(handle: i64) {
        drop(Box::from_raw(handle as *mut Core));
    }

    fn dispatch(&self, unix_ms: i64, steady_ms: i64, event: &str) -> Result<String, Failure> {
        let event = serde_json::from_str(event)?;
        self.run(|engine| Ok(serde_json::to_string(&engine.dispatch(event, now(unix_ms, steady_ms))?)?))
    }

    fn restore(&self, unix_ms: i64, steady_ms: i64) -> Result<String, Failure> {
        self.run(|engine| Ok(serde_json::to_string(&engine.restore(now(unix_ms, steady_ms))?)?))
    }

    fn snapshot(&self, unix_ms: i64, steady_ms: i64) -> Result<String, Failure> {
        self.run(|engine| Ok(serde_json::to_string(&engine.snapshot(now(unix_ms, steady_ms))?)?))
    }

    fn answer(&self, unix_ms: i64, steady_ms: i64, query: &str) -> Result<String, Failure> {
        let query = serde_json::from_str(query)?;
        self.run(|engine| Ok(serde_json::to_string(&engine.answer(query, now(unix_ms, steady_ms))?)?))
    }

    fn run<T>(&self, work: impl FnOnce(&mut Engine) -> Result<T, Failure>) -> Result<T, Failure> {
        let mut engine = self.0.lock().map_err(|_| "ядро остановилось после сбоя")?;
        work(&mut engine)
    }
}

fn now(unix_ms: i64, steady_ms: i64) -> Now {
    Now { unix_ms: unix_ms.max(0) as u64, steady_ms: steady_ms.max(0) as u64 }
}
