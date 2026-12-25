use std::collections::HashMap;
use std::net::IpAddr;
use std::sync::{Arc, Mutex};
use std::time::Instant;

/// Ведро с жетонами: в среднем не больше `per_second`, рывком не больше `burst`.
pub struct Throttle {
    per_second: f64,
    burst: f64,
    left: f64,
    refilled: Instant,
}

impl Throttle {
    pub fn new(per_second: f64, burst: f64) -> Self {
        Self { per_second, burst, left: burst, refilled: Instant::now() }
    }

    pub fn allow(&mut self, cost: f64) -> bool {
        let now = Instant::now();
        let earned = now.duration_since(self.refilled).as_secs_f64() * self.per_second;
        self.left = (self.left + earned).min(self.burst);
        self.refilled = now;
        let enough = self.left >= cost;
        if enough {
            self.left -= cost;
        }
        enough
    }
}

/// Сколько соединений открыто с каждого адреса.
#[derive(Default)]
pub struct Guests(Mutex<HashMap<IpAddr, usize>>);

pub struct Guest {
    guests: Arc<Guests>,
    from: IpAddr,
}

impl Guests {
    const TOTAL: usize = 5_000;
    /// За одним адресом может сидеть целый роутер, но не весь интернет.
    const FROM_ONE: usize = 256;

    /// `None`: мест нет. Через туннель все приходят с этого же компьютера, поэтому местный адрес не ограничен.
    pub fn admit(self: &Arc<Self>, from: IpAddr) -> Option<Guest> {
        let mut guests = self.0.lock().unwrap();
        if guests.values().sum::<usize>() >= Self::TOTAL {
            return None;
        }
        let count = guests.entry(from).or_default();
        if *count >= Self::FROM_ONE && !from.is_loopback() {
            return None;
        }
        *count += 1;
        Some(Guest { guests: self.clone(), from })
    }
}

impl Drop for Guest {
    fn drop(&mut self) {
        let mut guests = self.guests.0.lock().unwrap();
        if let Some(count) = guests.get_mut(&self.from) {
            *count -= 1;
            if *count == 0 {
                guests.remove(&self.from);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn throttle_stops_a_flood() {
        let mut throttle = Throttle::new(1.0, 3.0);
        assert_eq!((0..10).filter(|_| throttle.allow(1.0)).count(), 3);
    }

    #[test]
    fn one_address_cannot_take_all_places() {
        let guests = Arc::new(Guests::default());
        let from: IpAddr = "192.168.1.7".parse().unwrap();
        let inside: Vec<_> = (0..Guests::FROM_ONE + 5).filter_map(|_| guests.admit(from)).collect();
        assert_eq!(inside.len(), Guests::FROM_ONE);
        assert!(guests.admit("192.168.1.8".parse().unwrap()).is_some());
        drop(inside);
        assert!(guests.admit(from).is_some());
    }
}
