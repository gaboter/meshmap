use std::io;
use std::ptr::null_mut;

use windows_sys::Win32::Foundation::{ERROR_FILE_NOT_FOUND, ERROR_SUCCESS};
use windows_sys::Win32::System::Registry::{
    RegDeleteKeyValueW, RegGetValueW, RegSetKeyValueW, HKEY_CURRENT_USER, REG_SZ, RRF_RT_REG_SZ,
};

use super::wide;

const RUN: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
const NAME: &str = "meshmap";

/// Запуск вместе с Windows: запись в реестре текущего пользователя.
pub struct Autostart {
    key: Vec<u16>,
}

impl Default for Autostart {
    fn default() -> Self {
        Self { key: wide(RUN) }
    }
}

impl Autostart {
    pub fn is_on(&self) -> bool {
        // SAFETY: строки с нулём на конце, данные не запрашиваем, только проверяем, что запись есть.
        let found = unsafe {
            RegGetValueW(HKEY_CURRENT_USER, self.key.as_ptr(), wide(NAME).as_ptr(), RRF_RT_REG_SZ, null_mut(), null_mut(), null_mut())
        };
        found == ERROR_SUCCESS
    }

    pub fn set(&self, on: bool) -> io::Result<()> {
        let name = wide(NAME);
        let result = if on {
            let command = wide(&format!("\"{}\" --autostart", std::env::current_exe()?.display()));
            // SAFETY: размер указан в байтах и равен длине строки вместе с нулём.
            unsafe {
                RegSetKeyValueW(HKEY_CURRENT_USER, self.key.as_ptr(), name.as_ptr(), REG_SZ, command.as_ptr().cast(), (command.len() * 2) as u32)
            }
        } else {
            // SAFETY: обе строки с нулём на конце.
            unsafe { RegDeleteKeyValueW(HKEY_CURRENT_USER, self.key.as_ptr(), name.as_ptr()) }
        };
        match result {
            ERROR_SUCCESS | ERROR_FILE_NOT_FOUND => Ok(()),
            code => Err(io::Error::from_raw_os_error(code as i32)),
        }
    }
}

#[cfg(test)]
mod tests {
    use windows_sys::Win32::System::Registry::RegDeleteKeyW;

    use super::*;

    /// Проверяем в своём ключе: настоящий автозапуск тесты не трогают.
    #[test]
    fn record_appears_and_disappears() {
        let autostart = Autostart { key: wide(r"Software\meshmap-test") };
        assert!(!autostart.is_on());
        autostart.set(true).unwrap();
        assert!(autostart.is_on());
        autostart.set(false).unwrap();
        assert!(!autostart.is_on());
        // SAFETY: строка с нулём на конце.
        unsafe { RegDeleteKeyW(HKEY_CURRENT_USER, autostart.key.as_ptr()) };
    }
}
