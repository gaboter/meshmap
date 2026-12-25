use std::collections::HashMap;

use meshmap_proto::PlayerId;

use crate::session::smooth_rssi;
use crate::Millis;

/// Рекламу телефона рядом слышно хотя бы раз за это время.
const VISIBLE_FOR: Millis = 20_000;
/// Подключается тот, у кого номер меньше. Если он молчит, например потому что нас не видит,
/// через это время подключаемся сами. После обрыва ждём заново: встречные попытки мешают друг другу.
const POLITE_WAIT: Millis = 8_000;
const CONNECT_TIMEOUT: Millis = 25_000;
const FIRST_BACKOFF: Millis = 4_000;
const MAX_BACKOFF: Millis = 30_000;
/// Сосед стал слышен настолько лучше, что прежние неудачи уже ничего не значат.
const LOUDER_BY: i16 = 10;
/// Разница слабее одной ступени на выбор не влияет: на столько сигнал дрожит сам.
const SIGNAL_STEP: i16 = 10;

#[derive(Debug, Default)]
struct Candidate {
    first_seen: Millis,
    last_seen: Millis,
    not_before: Millis,
    failures: u32,
    rssi: Option<i8>,
    /// Каким был сигнал при последней неудаче.
    failed_rssi: Option<i8>,
}

impl Candidate {
    fn is_louder(&self) -> bool {
        matches!((self.rssi, self.failed_rssi), (Some(now), Some(then)) if i16::from(now) - i16::from(then) >= LOUDER_BY)
    }

    fn forgive(&mut self) {
        (self.failures, self.not_before) = (0, 0);
    }

    /// Чем меньше, тем сильнее сигнал.
    fn weakness(&self) -> i16 {
        self.rssi.map_or(i16::MAX, |rssi| -i16::from(rssi) / SIGNAL_STEP)
    }
}

/// Телефоны, которых слышно, но соединения с ними пока нет.
#[derive(Debug, Default)]
pub(crate) struct Peers {
    candidates: HashMap<PlayerId, Candidate>,
    connecting: Option<(PlayerId, Millis)>,
}

impl Peers {
    pub fn seen(&mut self, peer: PlayerId, rssi: Option<i8>, now: Millis) {
        let candidate = self.candidates.entry(peer).or_default();
        if candidate.last_seen == 0 {
            candidate.first_seen = now;
        } else if now.saturating_sub(candidate.last_seen) > VISIBLE_FOR {
            // Пропал и вернулся: место уже другое, прежние неудачи ни о чём не говорят.
            candidate.first_seen = now;
            candidate.rssi = None;
            candidate.forgive();
        }
        candidate.last_seen = now;
        candidate.rssi = rssi.map(|rssi| smooth_rssi(candidate.rssi, rssi)).or(candidate.rssi);
        if candidate.is_louder() {
            candidate.failed_rssi = None;
            candidate.forgive();
        }
    }

    pub fn connected(&mut self, peer: PlayerId) {
        if let Some(candidate) = self.candidates.get_mut(&peer) {
            candidate.failures = 0;
        }
        self.finish_attempt(peer);
    }

    /// Соединение не вышло или оборвалось. Каждая новая неудача удлиняет паузу.
    pub fn failed(&mut self, peer: PlayerId, now: Millis) {
        let candidate = self.candidates.entry(peer).or_default();
        let pause = FIRST_BACKOFF.saturating_mul(1 << candidate.failures.min(5)).min(MAX_BACKOFF);
        candidate.not_before = now + pause;
        candidate.failures += 1;
        candidate.failed_rssi = candidate.rssi;
        self.finish_attempt(peer);
    }

    /// Наше соединение оборвалось раньше, чем сосед назвал себя.
    pub fn attempt_failed(&mut self, now: Millis) {
        if let Some((peer, _)) = self.connecting {
            self.failed(peer, now);
        }
    }

    /// К кому подключиться прямо сейчас. Одновременно идёт только одна попытка.
    pub fn choose(&mut self, me: PlayerId, now: Millis, wanted: impl Fn(PlayerId) -> bool) -> Option<PlayerId> {
        if let Some((peer, started)) = self.connecting {
            if now.saturating_sub(started) < CONNECT_TIMEOUT {
                return None;
            }
            self.failed(peer, now);
        }
        let chosen = self
            .candidates
            .iter()
            .filter(|(_, c)| now.saturating_sub(c.last_seen) <= VISIBLE_FOR && now >= c.not_before)
            .filter(|(peer, c)| me < **peer || now.saturating_sub(c.first_seen.max(c.not_before)) >= POLITE_WAIT)
            .filter(|(peer, _)| wanted(**peer))
            .min_by_key(|(peer, c)| (c.failures, c.weakness(), **peer))
            .map(|(peer, _)| *peer)?;
        self.connecting = Some((chosen, now));
        Some(chosen)
    }

    fn finish_attempt(&mut self, peer: PlayerId) {
        self.connecting = self.connecting.filter(|(connecting, _)| *connecting != peer);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ME: PlayerId = PlayerId(1);
    const NEAR: PlayerId = PlayerId(9);
    const FAR: PlayerId = PlayerId(2);

    /// Три неудачи подряд: пауза дорастает до 16 секунд.
    fn unlucky(rssi: i8) -> Peers {
        let mut peers = Peers::default();
        peers.seen(FAR, Some(rssi), 1_000);
        (0..3).for_each(|_| peers.failed(FAR, 1_000));
        peers
    }

    #[test]
    fn pause_is_never_longer_than_half_a_minute() {
        let mut peers = unlucky(-90);
        (0..10).for_each(|_| peers.failed(FAR, 1_000));
        peers.seen(FAR, Some(-90), 20_000);
        peers.seen(FAR, Some(-90), 31_000);
        assert_eq!(peers.choose(ME, 30_999, |_| true), None);
        assert_eq!(peers.choose(ME, 31_000, |_| true), Some(FAR));
    }

    #[test]
    fn returned_peer_is_tried_at_once() {
        let mut peers = unlucky(-90);
        (0..10).for_each(|_| peers.failed(FAR, 1_000));
        peers.seen(FAR, Some(-90), 1_000 + VISIBLE_FOR);
        assert_eq!(peers.choose(ME, 1_000 + VISIBLE_FOR, |_| true), None, "не пропадал");
        let mut peers = unlucky(-90);
        (0..10).for_each(|_| peers.failed(FAR, 1_000));
        peers.seen(FAR, Some(-90), 1_001 + VISIBLE_FOR);
        assert_eq!(peers.choose(ME, 1_001 + VISIBLE_FOR, |_| true), Some(FAR));
    }

    #[test]
    fn much_stronger_signal_resets_the_pause() {
        let mut peers = unlucky(-90);
        (1..5).for_each(|n| peers.seen(FAR, Some(-84), 1_000 + n * 100));
        assert_eq!(peers.choose(ME, 1_500, |_| true), None, "обычная дрожь сигнала");
        (1..5).for_each(|n| peers.seen(FAR, Some(-65), 1_500 + n * 100));
        assert_eq!(peers.choose(ME, 2_000, |_| true), Some(FAR));
    }

    #[test]
    fn stronger_signal_wins_but_failures_matter_more() {
        let choose = |far: i8, near: i8, near_failed: bool| {
            let mut peers = Peers::default();
            peers.seen(FAR, Some(far), 1_000);
            peers.seen(NEAR, Some(near), 1_000);
            if near_failed {
                peers.failed(NEAR, 1_000);
                peers.seen(FAR, Some(far), 10_000);
                peers.seen(NEAR, Some(near), 10_000);
            }
            peers.choose(ME, 10_000, |_| true)
        };
        assert_eq!(choose(-88, -55, false), Some(NEAR));
        assert_eq!(choose(-58, -55, false), Some(FAR), "разница в пару дБ не важна, решает номер");
        assert_eq!(choose(-88, -55, true), Some(FAR));
    }
}
