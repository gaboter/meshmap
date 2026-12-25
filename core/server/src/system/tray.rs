use std::mem::{size_of, zeroed};
use std::ptr::{null, null_mut};
use std::sync::Mutex;

use tokio::sync::mpsc::UnboundedSender;
use windows_sys::core::PCWSTR;
use windows_sys::Win32::Foundation::{GlobalFree, HWND, LPARAM, LRESULT, POINT, WPARAM};
use windows_sys::Win32::System::DataExchange::{CloseClipboard, EmptyClipboard, OpenClipboard, SetClipboardData};
use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
use windows_sys::Win32::System::Memory::{GlobalAlloc, GlobalLock, GlobalUnlock, GMEM_MOVEABLE};
use windows_sys::Win32::System::Ole::CF_UNICODETEXT;
use windows_sys::Win32::UI::Shell::{
    ShellExecuteW, Shell_NotifyIconW, NIF_ICON, NIF_MESSAGE, NIF_TIP, NIM_ADD, NIM_DELETE, NIM_MODIFY, NOTIFYICONDATAW,
};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

use super::wide;

const ICON_CLICKED: u32 = WM_APP + 1;
const REFRESH: u32 = WM_APP + 2;
const OPEN_AGAIN: u32 = WM_APP + 3;
const QUIT_NOW: u32 = WM_APP + 4;

/// Что человек выбрал в меню у часов.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Wish {
    OpenPage,
    CopyLink,
    StopServer,
    Quit,
}

/// То, что меню показывает прямо сейчас.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Status {
    pub running: bool,
    pub phones: usize,
    pub link: Option<String>,
}

struct Shared {
    status: Status,
    wishes: UnboundedSender<Wish>,
}

/// У окна Windows нет своего места для данных попроще, а значок у программы один.
static SHARED: Mutex<Option<Shared>> = Mutex::new(None);

/// Значок у часов. Живёт в невидимом окне главного потока.
pub struct Tray {
    window: HWND,
}

/// Ручка, которой значок трогают из других потоков.
#[derive(Clone, Copy)]
pub struct TrayHandle(isize);

/// Просит уже запущенную программу открыть страницу. `false`: такой программы нет.
pub fn wake_running(id: &str) -> bool {
    // SAFETY: имя класса с нулём на конце, сообщение без указателей.
    unsafe {
        let window = FindWindowW(wide(id).as_ptr(), null());
        if window.is_null() {
            return false;
        }
        AllowSetForegroundWindow(ASFW_ANY);
        PostMessageW(window, OPEN_AGAIN, 0, 0) != 0
    }
}

/// Открывает адрес в браузере по умолчанию.
pub fn open_in_browser(address: &str) {
    // SAFETY: все строки с нулём на конце.
    unsafe { ShellExecuteW(null_mut(), wide("open").as_ptr(), wide(address).as_ptr(), null(), null(), SW_SHOWNORMAL) };
}

/// Спрашивает поверх всех окон, как в диалоге С6б.
pub fn ask_to_stop() -> bool {
    let text = "Остановить сервер?\n\nОтряд останется на связи через Bluetooth. Когда сервер запустится снова, телефоны подключатся сами.";
    let look = MB_YESNO | MB_ICONQUESTION | MB_DEFBUTTON2 | MB_TOPMOST | MB_SETFOREGROUND;
    // SAFETY: обе строки с нулём на конце.
    unsafe { MessageBoxW(null_mut(), wide(text).as_ptr(), wide("meshmap").as_ptr(), look) == IDYES }
}

/// Показывает сообщение, когда страницы ещё нет: например, программа не смогла запуститься.
pub fn complain(text: &str) {
    // SAFETY: обе строки с нулём на конце.
    unsafe { MessageBoxW(null_mut(), wide(text).as_ptr(), wide("meshmap").as_ptr(), MB_OK | MB_ICONERROR) };
}

impl Tray {
    /// `id` отличает эту копию программы от других: по нему её находит второй запуск.
    pub fn new(id: &str, wishes: UnboundedSender<Wish>) -> Self {
        *SHARED.lock().unwrap() = Some(Shared { status: Status::default(), wishes });
        let class = wide(id);
        // SAFETY: класс и окно создаёт один и тот же поток, строки живут до конца вызовов.
        let window = unsafe {
            let module = GetModuleHandleW(null());
            let look = WNDCLASSW { lpfnWndProc: Some(on_message), hInstance: module, lpszClassName: class.as_ptr(), ..zeroed() };
            RegisterClassW(&look);
            CreateWindowExW(0, class.as_ptr(), class.as_ptr(), 0, 0, 0, 0, 0, null_mut(), null_mut(), module, null())
        };
        put_icon(window, NIM_ADD);
        Self { window }
    }

    pub fn handle(&self) -> TrayHandle {
        TrayHandle(self.window as isize)
    }

    /// Крутит сообщения Windows, пока программу не закроют.
    pub fn run(self) {
        // SAFETY: обычный цикл сообщений своего потока.
        unsafe {
            let mut message = zeroed();
            while GetMessageW(&mut message, null_mut(), 0, 0) > 0 {
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
        }
        put_icon(self.window, NIM_DELETE);
    }
}

impl TrayHandle {
    pub fn show(self, status: Status) {
        let mut shared = SHARED.lock().unwrap();
        let Some(shared) = shared.as_mut().filter(|shared| shared.status != status) else { return };
        shared.status = status;
        self.post(REFRESH);
    }

    pub fn quit(self) {
        self.post(QUIT_NOW);
    }

    fn post(self, message: u32) {
        // SAFETY: если окна уже нет, Windows просто вернёт ошибку.
        unsafe { PostMessageW(self.0 as HWND, message, 0, 0) };
    }
}

unsafe extern "system" fn on_message(window: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    match message {
        ICON_CLICKED if matches!(lparam as u32, WM_LBUTTONUP) => wish(Wish::OpenPage),
        ICON_CLICKED if matches!(lparam as u32, WM_RBUTTONUP | WM_CONTEXTMENU) => show_menu(window),
        OPEN_AGAIN => wish(Wish::OpenPage),
        REFRESH => put_icon(window, NIM_MODIFY),
        QUIT_NOW => PostQuitMessage(0),
        // Проводник перезапустился и забыл все значки.
        message if message == RegisterWindowMessageW(wide("TaskbarCreated").as_ptr()) => put_icon(window, NIM_ADD),
        _ => return DefWindowProcW(window, message, wparam, lparam),
    }
    0
}

fn wish(wish: Wish) {
    if let Some(shared) = SHARED.lock().unwrap().as_ref() {
        let _ = shared.wishes.send(wish);
    }
}

fn status() -> Status {
    SHARED.lock().unwrap().as_ref().map(|shared| shared.status.clone()).unwrap_or_default()
}

fn title(status: &Status) -> String {
    if status.running { format!("Сервер работает, телефонов: {}", status.phones) } else { "Сервер остановлен".into() }
}

fn put_icon(window: HWND, action: u32) {
    // SAFETY: структура заполнена целиком, лишнее обнулено.
    unsafe {
        let mut icon: NOTIFYICONDATAW = zeroed();
        icon.cbSize = size_of::<NOTIFYICONDATAW>() as u32;
        icon.hWnd = window;
        icon.uID = 1;
        icon.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
        icon.uCallbackMessage = ICON_CLICKED;
        // Значок номер 1 кладёт в программу build.rs.
        icon.hIcon = LoadIconW(GetModuleHandleW(null()), 1 as PCWSTR);
        for (to, from) in icon.szTip.iter_mut().zip(wide(&format!("meshmap. {}", title(&status())))) {
            *to = from;
        }
        Shell_NotifyIconW(action, &icon);
    }
}

unsafe fn show_menu(window: HWND) {
    let status = status();
    let menu = CreatePopupMenu();
    let add = |id: usize, text: &str, enabled: bool| {
        AppendMenuW(menu, MF_STRING | if enabled { 0 } else { MF_GRAYED }, id, wide(text).as_ptr());
    };
    add(100, &title(&status), false);
    AppendMenuW(menu, MF_SEPARATOR, 0, null());
    add(1, "Открыть карту", true);
    add(2, "Скопировать ссылку", status.link.is_some());
    add(3, "Остановить сервер", status.running);
    AppendMenuW(menu, MF_SEPARATOR, 0, null());
    add(4, "Закрыть meshmap", true);
    SetMenuDefaultItem(menu, 1, 0);

    let mut at: POINT = zeroed();
    GetCursorPos(&mut at);
    // Без этого меню не закроется, если щёлкнуть мимо.
    SetForegroundWindow(window);
    let chosen = TrackPopupMenu(menu, TPM_RETURNCMD | TPM_RIGHTBUTTON | TPM_NONOTIFY, at.x, at.y, 0, window, null());
    DestroyMenu(menu);
    match chosen {
        1 => wish(Wish::OpenPage),
        2 => wish(Wish::CopyLink),
        3 => wish(Wish::StopServer),
        4 => wish(Wish::Quit),
        _ => {}
    }
}

/// Кладёт текст в буфер обмена. `false`: буфер занят другой программой.
pub fn copy(text: &str) -> bool {
    let text = wide(text);
    // SAFETY: память размером ровно с текст, после успешного SetClipboardData ею владеет Windows.
    unsafe {
        if OpenClipboard(null_mut()) == 0 {
            return false;
        }
        EmptyClipboard();
        let memory = GlobalAlloc(GMEM_MOVEABLE, text.len() * 2);
        let place = GlobalLock(memory).cast::<u16>();
        let copied = !place.is_null() && {
            place.copy_from_nonoverlapping(text.as_ptr(), text.len());
            GlobalUnlock(memory);
            !SetClipboardData(CF_UNICODETEXT.into(), memory).is_null()
        };
        if !copied {
            GlobalFree(memory);
        }
        CloseClipboard();
        copied
    }
}
