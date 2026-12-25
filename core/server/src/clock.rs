use std::sync::OnceLock;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

use meshmap_engine::Now;

pub fn unix_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |time| time.as_millis() as u64)
}

pub fn now() -> Now {
    static START: OnceLock<Instant> = OnceLock::new();
    Now { unix_ms: unix_ms(), steady_ms: START.get_or_init(Instant::now).elapsed().as_millis() as u64 }
}
