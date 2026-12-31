//! Функции для iPhone: их зовёт Swift. Описание для него лежит в `app/ios/Core/meshmap_core.h`.

use std::ffi::{c_char, CStr, CString};
use std::ptr::null_mut;

use crate::{Core, Failure};

/// Ответ ядра. `text` надо вернуть в `meshmap_free`. `handle` заполнен только у `meshmap_open`.
#[repr(C)]
pub struct Reply {
    text: *mut c_char,
    failed: bool,
    handle: i64,
}

impl From<Result<String, Failure>> for Reply {
    fn from(reply: Result<String, Failure>) -> Self {
        let failed = reply.is_err();
        let text = reply.unwrap_or_else(|error| error.to_string());
        // Нулевых байтов в JSON не бывает, а в тексте ошибки они ни к чему.
        let text = CString::new(text.replace('\0', "")).map_or(null_mut(), CString::into_raw);
        Reply { text, failed, handle: 0 }
    }
}

/// # Safety
/// Все строки здесь и ниже заканчиваются нулём и живут до конца вызова.
#[no_mangle]
pub unsafe extern "C" fn meshmap_open(path: *const c_char) -> Reply {
    match read(path).and_then(Core::open) {
        Ok(handle) => Reply { handle, ..Ok(String::new()).into() },
        Err(error) => Err(error).into(),
    }
}

/// # Safety
/// `handle` получен из `meshmap_open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "C" fn meshmap_dispatch(handle: i64, unix_ms: i64, steady_ms: i64, event: *const c_char) -> Reply {
    read(event).and_then(|event| Core::at(handle).dispatch(unix_ms, steady_ms, event)).into()
}

/// # Safety
/// `handle` получен из `meshmap_open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "C" fn meshmap_restore(handle: i64, unix_ms: i64, steady_ms: i64) -> Reply {
    Core::at(handle).restore(unix_ms, steady_ms).into()
}

/// # Safety
/// `handle` получен из `meshmap_open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "C" fn meshmap_snapshot(handle: i64, unix_ms: i64, steady_ms: i64) -> Reply {
    Core::at(handle).snapshot(unix_ms, steady_ms).into()
}

/// # Safety
/// `handle` получен из `meshmap_open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "C" fn meshmap_answer(handle: i64, unix_ms: i64, steady_ms: i64, query: *const c_char) -> Reply {
    read(query).and_then(|query| Core::at(handle).answer(unix_ms, steady_ms, query)).into()
}

/// # Safety
/// `handle` получен из `meshmap_open`, после этого вызова он недействителен.
#[no_mangle]
pub unsafe extern "C" fn meshmap_close(handle: i64) {
    Core::close(handle);
}

/// # Safety
/// `text` пришёл в [`Reply`] и ещё не возвращён.
#[no_mangle]
pub unsafe extern "C" fn meshmap_free(text: *mut c_char) {
    if !text.is_null() {
        drop(CString::from_raw(text));
    }
}

unsafe fn read<'a>(text: *const c_char) -> Result<&'a str, Failure> {
    Ok(CStr::from_ptr(text).to_str()?)
}

#[cfg(test)]
mod tests {
    use super::*;

    unsafe fn text(reply: Reply) -> (String, bool) {
        let text = CStr::from_ptr(reply.text).to_str().unwrap().to_owned();
        meshmap_free(reply.text);
        (text, reply.failed)
    }

    #[test]
    fn swift_can_open_ask_and_see_errors() {
        unsafe {
            let opened = meshmap_open(c":memory:".as_ptr());
            assert!(!opened.failed);
            let core = opened.handle;
            meshmap_free(opened.text);

            assert!(!text(meshmap_restore(core, 1_000, 1_000)).1);
            let (outcome, failed) = text(meshmap_dispatch(core, 1_000, 1_000, c"{\"type\":\"setCallsign\",\"callsign\":\"Лис\"}".as_ptr()));
            assert!(!failed && outcome.contains("\"changed\":true"), "{outcome}");
            let (snapshot, failed) = text(meshmap_snapshot(core, 1_000, 1_000));
            assert!(!failed && snapshot.contains("Лис"), "{snapshot}");
            assert!(!text(meshmap_answer(core, 1_000, 1_000, c"{\"type\":\"links\"}".as_ptr())).1);
            assert!(text(meshmap_dispatch(core, 1_000, 1_000, c"не JSON".as_ptr())).1);
            meshmap_close(core);
        }
    }
}
