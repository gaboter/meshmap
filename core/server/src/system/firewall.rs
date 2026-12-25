//! Брандмауэр Windows: пускает ли он телефоны к этой программе.
//!
//! Читать правила может кто угодно, менять только администратор. Поэтому разрешение добавляет вторая
//! копия программы, которую Windows запускает с правами администратора, если человек согласился.

use std::io;
use std::mem::{size_of, zeroed};
use std::path::Path;

use windows::core::{Interface, BSTR};
use windows::Win32::Foundation::{VARIANT_FALSE, VARIANT_TRUE};
use windows::Win32::NetworkManagement::WindowsFirewall::{
    INetFwPolicy2, INetFwRule, INetFwRule3, INetFwRules, NetFwPolicy2, NetFwRule, NET_FW_ACTION_ALLOW, NET_FW_ACTION_BLOCK, NET_FW_IP_PROTOCOL_ANY,
    NET_FW_IP_PROTOCOL_TCP, NET_FW_PROFILE2_ALL, NET_FW_PROFILE2_DOMAIN, NET_FW_PROFILE2_PRIVATE, NET_FW_PROFILE2_PUBLIC, NET_FW_RULE_DIR_IN,
};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CoUninitialize, CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED};
use windows::Win32::System::Ole::IEnumVARIANT;
use windows::Win32::System::Variant::VARIANT;
use windows_sys::Win32::Foundation::{CloseHandle, ERROR_CANCELLED, WAIT_OBJECT_0};
use windows_sys::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject, INFINITE};
use windows_sys::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};
use windows_sys::Win32::UI::WindowsAndMessaging::SW_HIDE;

use super::wide;

/// С этим словом программа запускается, только чтобы добавить правило.
pub const ALLOW: &str = "--allow-phones";
const RULE: &str = "meshmap, телефоны отряда";
const ABOUT: &str = "Телефоны из этой же сети подключаются к серверу отряда meshmap.";
const NEIGHBOURS: &str = "LocalSubnet";

/// Дойдут ли телефоны из местной сети до порта.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Gate {
    Open,
    /// Ни одно правило не пускает.
    NoRule,
    /// Есть прямой запрет, он сильнее любого разрешения.
    Forbidden,
}

/// Что вышло, когда попросили разрешение.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Consent {
    Given,
    /// Человек ответил «Нет» в окне Windows.
    Declined,
}

/// Правило для входящих, которое сейчас действует.
#[derive(Debug, Clone)]
struct Rule {
    allows: bool,
    profiles: i32,
    /// Пусто: для любой программы.
    program: String,
    protocol: i32,
    ports: String,
    remotes: String,
}

/// Вид сети, к которой подключён компьютер.
#[derive(Debug, Clone, Copy)]
struct Profile {
    kind: i32,
    guarded: bool,
    /// Закрыто всё, даже разрешённое правилами.
    shut: bool,
    allows_by_default: bool,
}

pub fn check(port: u16) -> windows::core::Result<Gate> {
    let _com = Com::start()?;
    let policy = policy()?;
    let program = program();
    // SAFETY: обычные вызовы COM, указатели живут внутри `policy`.
    let rules: Vec<Rule> = unsafe { every(&policy.Rules()?)? }.iter().filter_map(|rule| read(rule).ok().flatten()).collect();
    Ok(judge(&profiles(&policy)?, &rules, &program, port))
}

/// Показывает окно Windows и ждёт ответа человека.
pub fn ask(port: u16) -> io::Result<Consent> {
    let (verb, program, words) = (wide("runas"), wide(&program()), wide(&format!("{ALLOW} {port}")));
    // SAFETY: строки с нулём на конце живут до конца функции, ручку процесса закрываем сами.
    unsafe {
        let mut run: SHELLEXECUTEINFOW = zeroed();
        run.cbSize = size_of::<SHELLEXECUTEINFOW>() as u32;
        run.fMask = SEE_MASK_NOCLOSEPROCESS;
        run.lpVerb = verb.as_ptr();
        run.lpFile = program.as_ptr();
        run.lpParameters = words.as_ptr();
        run.nShow = SW_HIDE;
        if ShellExecuteExW(&mut run) == 0 {
            let error = io::Error::last_os_error();
            return if error.raw_os_error() == Some(ERROR_CANCELLED as i32) { Ok(Consent::Declined) } else { Err(error) };
        }
        let mut code = 1;
        let ended = WaitForSingleObject(run.hProcess, INFINITE) == WAIT_OBJECT_0 && GetExitCodeProcess(run.hProcess, &mut code) != 0;
        CloseHandle(run.hProcess);
        if ended && code == 0 { Ok(Consent::Given) } else { Err(io::Error::other("правило не добавилось")) }
    }
}

/// Пускает к этой программе телефоны из местной сети. Работает только с правами администратора.
pub fn allow(port: u16) -> windows::core::Result<()> {
    let _com = Com::start()?;
    let program = program();
    // SAFETY: обычные вызовы COM, все объекты живут до конца функции.
    unsafe {
        let rules = policy()?.Rules()?;
        let mut ours = None;
        for rule in every(&rules)? {
            if rule.Direction()? != NET_FW_RULE_DIR_IN || !same(&rule.ApplicationName()?.to_string(), &program) {
                continue;
            }
            // Запрет Windows ставит сама, когда на её вопрос о доступе к сети ответили отказом.
            if rule.Action()? == NET_FW_ACTION_BLOCK {
                rule.SetEnabled(VARIANT_FALSE)?;
            } else if rule.Name()? == RULE {
                ours = Some(rule);
            }
        }
        let known = ours.is_some();
        let rule: INetFwRule = ours.map_or_else(|| CoCreateInstance(&NetFwRule, None, CLSCTX_INPROC_SERVER), Ok)?;
        rule.SetName(&RULE.into())?;
        rule.SetDescription(&ABOUT.into())?;
        rule.SetApplicationName(&BSTR::from(program))?;
        rule.SetProtocol(NET_FW_IP_PROTOCOL_TCP.0)?;
        rule.SetLocalPorts(&BSTR::from(port.to_string()))?;
        rule.SetRemoteAddresses(&NEIGHBOURS.into())?;
        rule.SetDirection(NET_FW_RULE_DIR_IN)?;
        rule.SetAction(NET_FW_ACTION_ALLOW)?;
        rule.SetProfiles(NET_FW_PROFILE2_ALL.0)?;
        rule.SetEnabled(VARIANT_TRUE)?;
        if known { Ok(()) } else { rules.Add(&rule) }
    }
}

/// Худшее, что ждёт телефон в сетях, к которым компьютер подключён сейчас.
fn judge(profiles: &[Profile], rules: &[Rule], program: &str, port: u16) -> Gate {
    let ours: Vec<&Rule> = rules.iter().filter(|rule| rule.is_about(program, port)).collect();
    let gate = |profile: &Profile| {
        let here = |allows: bool| ours.iter().any(|rule| rule.allows == allows && rule.profiles & profile.kind != 0);
        match () {
            () if !profile.guarded => Gate::Open,
            () if profile.shut || here(false) => Gate::Forbidden,
            () if profile.allows_by_default || here(true) => Gate::Open,
            () => Gate::NoRule,
        }
    };
    profiles.iter().map(gate).max().unwrap_or(Gate::Open)
}

impl Rule {
    fn is_about(&self, program: &str, port: u16) -> bool {
        let everyone = |list: &str| list.is_empty() || list == "*";
        (self.program.is_empty() || same(&self.program, program))
            && [NET_FW_IP_PROTOCOL_TCP.0, NET_FW_IP_PROTOCOL_ANY.0].contains(&self.protocol)
            && (everyone(&self.ports) || self.ports.split(',').any(|ports| has(ports, port)))
            && (everyone(&self.remotes) || self.remotes.split(',').any(|place| place.trim().eq_ignore_ascii_case(NEIGHBOURS)))
    }
}

/// `ports`: один порт или промежуток вида `5000-5010`.
fn has(ports: &str, port: u16) -> bool {
    let (first, last) = ports.split_once('-').unwrap_or((ports, ports));
    matches!((first.trim().parse::<u16>(), last.trim().parse::<u16>()), (Ok(first), Ok(last)) if (first..=last).contains(&port))
}

fn same(one: &str, other: &str) -> bool {
    one.to_lowercase() == other.to_lowercase()
}

fn program() -> String {
    std::env::current_exe().as_deref().map(Path::to_string_lossy).map(Into::into).unwrap_or_default()
}

fn policy() -> windows::core::Result<INetFwPolicy2> {
    // SAFETY: COM уже включён, см. `Com`.
    unsafe { CoCreateInstance(&NetFwPolicy2, None, CLSCTX_INPROC_SERVER) }
}

fn profiles(policy: &INetFwPolicy2) -> windows::core::Result<Vec<Profile>> {
    // SAFETY: обычные вызовы COM.
    unsafe {
        let now = policy.CurrentProfileTypes()?;
        let kinds = [NET_FW_PROFILE2_DOMAIN, NET_FW_PROFILE2_PRIVATE, NET_FW_PROFILE2_PUBLIC].into_iter().filter(|kind| now & kind.0 != 0);
        kinds
            .map(|kind| {
                Ok(Profile {
                    kind: kind.0,
                    guarded: policy.get_FirewallEnabled(kind)?.as_bool(),
                    shut: policy.get_BlockAllInboundTraffic(kind)?.as_bool(),
                    allows_by_default: policy.get_DefaultInboundAction(kind)? == NET_FW_ACTION_ALLOW,
                })
            })
            .collect()
    }
}

unsafe fn every(rules: &INetFwRules) -> windows::core::Result<Vec<INetFwRule>> {
    let list: IEnumVARIANT = rules._NewEnum()?.cast()?;
    let mut found = Vec::new();
    loop {
        let (mut next, mut count) = ([VARIANT::default()], 0);
        if list.Next(&mut next, &mut count).is_err() || count == 0 {
            return Ok(found);
        }
        // SAFETY: Windows отдаёт правила как IDispatch.
        let rule = (*next[0].Anonymous.Anonymous).Anonymous.pdispVal.as_ref().map(Interface::cast::<INetFwRule>);
        found.extend(rule.transpose()?);
    }
}

/// `None`: правило нас не касается.
fn read(rule: &INetFwRule) -> windows::core::Result<Option<Rule>> {
    // SAFETY: обычные вызовы COM.
    unsafe {
        if !rule.Enabled()?.as_bool() || rule.Direction()? != NET_FW_RULE_DIR_IN {
            return Ok(None);
        }
        // Правила приложений из магазина и служб выглядят как «для любой программы», но к нам не относятся.
        // Номер пакета Windows отдаёт не всегда, зато у таких правил есть владелец.
        let store: INetFwRule3 = rule.cast()?;
        if !store.LocalAppPackageId()?.is_empty() || !store.LocalUserOwner()?.is_empty() || !rule.ServiceName()?.is_empty() {
            return Ok(None);
        }
        Ok(Some(Rule {
            allows: rule.Action()? == NET_FW_ACTION_ALLOW,
            profiles: rule.Profiles()?,
            program: rule.ApplicationName()?.to_string(),
            protocol: rule.Protocol()?,
            ports: rule.LocalPorts().map(|ports| ports.to_string()).unwrap_or_default(),
            remotes: rule.RemoteAddresses()?.to_string(),
        }))
    }
}

/// COM включают в каждом потоке отдельно.
struct Com;

impl Com {
    fn start() -> windows::core::Result<Self> {
        // SAFETY: парный вызов в `drop`.
        unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) }.ok()?;
        Ok(Self)
    }
}

impl Drop for Com {
    fn drop(&mut self) {
        // SAFETY: был успешный CoInitializeEx в этом же потоке.
        unsafe { CoUninitialize() };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const US: &str = r"C:\meshmap\meshmap.exe";
    const PUBLIC: Profile = Profile { kind: 4, guarded: true, shut: false, allows_by_default: false };

    fn rule(allows: bool, program: &str, ports: &str, remotes: &str) -> Rule {
        Rule { allows, profiles: NET_FW_PROFILE2_ALL.0, program: program.into(), protocol: 6, ports: ports.into(), remotes: remotes.into() }
    }

    fn gate(rules: &[Rule]) -> Gate {
        judge(&[PUBLIC], rules, US, 47800)
    }

    #[test]
    fn only_a_rule_for_us_opens_the_gate() {
        assert_eq!(gate(&[]), Gate::NoRule);
        assert_eq!(gate(&[rule(true, &US.to_uppercase(), "47800", "LocalSubnet")]), Gate::Open);
        assert_eq!(gate(&[rule(true, "", "5000, 47000-48000", "*")]), Gate::Open);
        for other in [rule(true, r"C:\other.exe", "*", "*"), rule(true, US, "47801", "*"), rule(true, US, "*", "10.0.0.5")] {
            assert_eq!(gate(&[other]), Gate::NoRule);
        }
        assert_eq!(gate(&[Rule { profiles: 2, ..rule(true, US, "*", "*") }]), Gate::NoRule);
        assert_eq!(gate(&[Rule { protocol: 17, ..rule(true, US, "*", "*") }]), Gate::NoRule);
    }

    #[test]
    fn ban_is_stronger_than_permission() {
        assert_eq!(gate(&[rule(true, US, "*", "*"), rule(false, US, "*", "*")]), Gate::Forbidden);
        let open = [rule(true, US, "*", "*")];
        assert_eq!(judge(&[Profile { shut: true, ..PUBLIC }], &open, US, 47800), Gate::Forbidden);
        // Хотя бы одна из сетей закрыта, значит, телефон может не попасть.
        let home = Profile { kind: 2, guarded: false, ..PUBLIC };
        assert_eq!(judge(&[home], &[], US, 47800), Gate::Open);
        assert_eq!(judge(&[home, PUBLIC], &[], US, 47800), Gate::NoRule);
    }

    /// Правила этого компьютера только читаем. Для проверочной программы разрешения быть не может.
    #[test]
    fn real_rules_can_be_read() {
        let gate = check(48800).unwrap();
        let _com = Com::start().unwrap();
        if profiles(&policy().unwrap()).unwrap().iter().any(|profile| profile.guarded && !profile.allows_by_default) {
            assert_ne!(gate, Gate::Open);
        }
    }
}
