use std::net::Ipv4Addr;

use windows_sys::Win32::Foundation::{ERROR_BUFFER_OVERFLOW, ERROR_SUCCESS};
use windows_sys::Win32::NetworkManagement::IpHelper::{
    GetAdaptersAddresses, GAA_FLAG_INCLUDE_GATEWAYS, GAA_FLAG_SKIP_ANYCAST, GAA_FLAG_SKIP_DNS_SERVER, GAA_FLAG_SKIP_MULTICAST, IF_TYPE_IEEE80211,
    IF_TYPE_PROP_VIRTUAL, IF_TYPE_SOFTWARE_LOOPBACK, IF_TYPE_TUNNEL, IP_ADAPTER_ADDRESSES_LH,
};
use windows_sys::Win32::NetworkManagement::Ndis::IfOperStatusUp;
use windows_sys::Win32::Networking::WinSock::{AF_INET, SOCKADDR_IN};

/// VPN. Телефон из местной сети по такому адресу не попадёт никогда, в код он не идёт.
const VPN: [&str; 8] = ["vpn", "tunnel", "tap-", "wintun", "wireguard", "tailscale", "zerotier", "outline"];
/// Адаптеры программ. Берём, только если других нет: у Hyper-V через такой бывает настоящая сеть.
const VIRTUAL: [&str; 5] = ["virtual", "hyper-v", "vmware", "vethernet", "bluetooth"];
/// Раздача Wi-Fi самим ноутбуком: по названию виртуальная, но телефоны подключаются именно к ней.
const HOTSPOT: &str = "wi-fi direct";

#[derive(Debug, Clone, PartialEq, Eq)]
struct Adapter {
    address: Ipv4Addr,
    name: String,
    wifi: bool,
    gateway: bool,
    tunnel: bool,
}

/// Адреса этого компьютера в местных сетях, самый полезный первым. Без сети остаётся только он сам.
pub fn addresses() -> Vec<Ipv4Addr> {
    choose(read())
}

fn choose(mut adapters: Vec<Adapter>) -> Vec<Ipv4Addr> {
    let hotspot = |adapter: &Adapter| adapter.name.contains(HOTSPOT);
    let real = |adapter: &Adapter| hotspot(adapter) || !VIRTUAL.iter().any(|word| adapter.name.contains(word));
    let vpn = |adapter: &Adapter| adapter.tunnel || VPN.iter().any(|word| adapter.name.contains(word));
    adapters.retain(|adapter| !vpn(adapter) && !adapter.address.is_loopback() && !adapter.address.is_link_local() && !adapter.address.is_unspecified());
    if adapters.iter().any(real) {
        adapters.retain(real);
    }
    adapters.sort_by_key(|adapter| (!(adapter.gateway || hotspot(adapter)), !adapter.wifi));
    let mut found: Vec<_> = adapters.into_iter().map(|adapter| adapter.address).collect();
    found.dedup();
    if found.is_empty() {
        found.push(Ipv4Addr::LOCALHOST);
    }
    found
}

fn read() -> Vec<Adapter> {
    let flags = GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER | GAA_FLAG_INCLUDE_GATEWAYS;
    let mut size = 32 * 1024u32;
    // Пока спрашиваем, адаптеров может прибавиться, поэтому несколько попыток.
    for _ in 0..4 {
        // u64 даёт выравнивание, которого ждёт Windows.
        let mut buffer = vec![0u64; size.div_ceil(8) as usize];
        let first = buffer.as_mut_ptr().cast::<IP_ADAPTER_ADDRESSES_LH>();
        // SAFETY: буфер не меньше `size` байт и живёт, пока мы читаем список.
        match unsafe { GetAdaptersAddresses(AF_INET.into(), flags, std::ptr::null(), first, &mut size) } {
            // SAFETY: Windows заполнила буфер связным списком.
            ERROR_SUCCESS => return unsafe { walk(first) },
            ERROR_BUFFER_OVERFLOW => {}
            _ => break,
        }
    }
    Vec::new()
}

/// # Safety
/// `adapter` указывает на список, который вернула `GetAdaptersAddresses`, или пуст.
unsafe fn walk(mut adapter: *const IP_ADAPTER_ADDRESSES_LH) -> Vec<Adapter> {
    let mut found = Vec::new();
    while let Some(current) = adapter.as_ref() {
        adapter = current.Next;
        if current.OperStatus != IfOperStatusUp || current.IfType == IF_TYPE_SOFTWARE_LOOPBACK {
            continue;
        }
        let name = format!("{} {}", text(current.Description), text(current.FriendlyName)).to_lowercase();
        let mut unicast = current.FirstUnicastAddress;
        while let Some(address) = unicast.as_ref() {
            unicast = address.Next;
            let Some(socket) = address.Address.lpSockaddr.cast::<SOCKADDR_IN>().as_ref().filter(|socket| socket.sin_family == AF_INET) else { continue };
            let address = Ipv4Addr::from(u32::from_be(socket.sin_addr.S_un.S_addr));
            let gateway = !current.FirstGatewayAddress.is_null();
            let (wifi, tunnel) = (current.IfType == IF_TYPE_IEEE80211, [IF_TYPE_PROP_VIRTUAL, IF_TYPE_TUNNEL].contains(&current.IfType));
            found.push(Adapter { address, name: name.clone(), wifi, gateway, tunnel });
        }
    }
    found
}

unsafe fn text(start: *const u16) -> String {
    if start.is_null() {
        return String::new();
    }
    let length = (0..512).take_while(|at| *start.add(*at) != 0).count();
    String::from_utf16_lossy(std::slice::from_raw_parts(start, length))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn adapter(address: [u8; 4], name: &str, wifi: bool, gateway: bool) -> Adapter {
        Adapter { address: address.into(), name: name.into(), wifi, gateway, tunnel: false }
    }

    #[test]
    fn real_network_wins_over_virtual_ones() {
        let found = choose(vec![
            adapter([172, 20, 0, 1], "hyper-v virtual ethernet adapter", false, false),
            adapter([10, 8, 0, 2], "wireguard tunnel", false, true),
            adapter([192, 168, 1, 5], "realtek pcie gbe", false, true),
            adapter([192, 168, 1, 6], "intel wi-fi 6", true, true),
            adapter([169, 254, 3, 3], "realtek usb", false, false),
            adapter([192, 168, 137, 1], "microsoft wi-fi direct virtual adapter", true, false),
        ]);
        assert_eq!(found, [[192, 168, 1, 6], [192, 168, 137, 1], [192, 168, 1, 5]].map(Ipv4Addr::from));
    }

    /// Набор с настоящего компьютера: кабель, две программы VPN и их адаптеры.
    #[test]
    fn vpn_never_gets_into_the_code() {
        let vpn = [
            Adapter { tunnel: true, ..adapter([172, 19, 0, 1], "happ-xray", false, true) },
            adapter([172, 19, 0, 1], "happ tunnel happ-xray", false, true),
            adapter([26, 10, 20, 30], "famatech radmin vpn ethernet adapter radmin vpn", false, true),
            adapter([10, 0, 85, 2], "tap-windows adapter v9 outline-tap0", false, true),
        ];
        let cable = adapter([192, 168, 1, 16], "realtek gaming 2.5gbe family controller ethernet 2", false, true);
        assert_eq!(choose(vpn.iter().cloned().chain([cable]).collect()), [Ipv4Addr::new(192, 168, 1, 16)]);
        assert_eq!(choose(vpn.to_vec()), [Ipv4Addr::LOCALHOST]);
    }

    #[test]
    fn something_is_better_than_nothing() {
        assert_eq!(choose(vec![adapter([172, 20, 0, 1], "hyper-v", false, false)]), [Ipv4Addr::new(172, 20, 0, 1)]);
        assert_eq!(choose(vec![]), [Ipv4Addr::LOCALHOST]);
        assert!(!addresses().is_empty());
    }
}
