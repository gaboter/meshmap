//! Всё, что программа просит у Windows напрямую.

pub mod adapters;
pub mod autostart;
pub mod awake;
pub mod firewall;
pub mod job;
pub mod secret;
pub mod tray;

/// Строка для Windows: UTF-16 с нулём на конце.
fn wide(text: &str) -> Vec<u16> {
    text.encode_utf16().chain([0]).collect()
}

/// Имя компьютера, каким его видит человек.
pub fn computer_name() -> String {
    std::env::var("COMPUTERNAME").ok().filter(|name| !name.is_empty()).unwrap_or_else(|| "Компьютер".into())
}

/// Сегодняшнее число по часам компьютера, например 20261225.
pub fn today() -> u32 {
    // SAFETY: функция только заполняет переданную структуру.
    let now = unsafe {
        let mut now = std::mem::zeroed();
        windows_sys::Win32::System::SystemInformation::GetLocalTime(&mut now);
        now
    };
    u32::from(now.wYear) * 10_000 + u32::from(now.wMonth) * 100 + u32::from(now.wDay)
}
