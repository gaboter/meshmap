use std::collections::HashMap;

use meshmap_proto::PlayerId;

use crate::Millis;

/// Рекламу телефона рядом слышно хотя бы раз за это время.
const VISIBLE_FOR: Millis = 20_000;
/// Подключается тот, у кого номер меньше. Если он молчит, например потому что нас не видит,
/// через это время подключаемся сами. После обрыва ждём заново: встречные попытки мешают друг другу.
const POLITE_WAIT: Millis = 8_000;
const CONNECT_TIMEOUT: Millis = 25_000;
const FIRST_BACKOFF: Millis = 4_000;
const MAX_BACKOFF: Millis = 120_000;

#[derive(Debug, Default)]
struct Candidate {
    first_seen: Millis,
    last_seen: Millis,
    not_before: Millis,
    failures: u32,
}

/// Телефоны, которых слышно, но соединения с ними пока нет.
#[derive(Debug, Default)]
pub(crate) struct Peers {
    candidates: HashMap<PlayerId, Candidate>,
    connecting: Option<(PlayerId, Millis)>,
}

impl Peers {
    pub fn seen(&mut self, peer: PlayerId, now: Millis) {
        let candidate = self.candidates.entry(peer).or_default();
        if now.saturating_sub(candidate.last_seen) > VISIBLE_FOR || candidate.last_seen == 0 {
            candidate.first_seen = now;
        }
        candidate.last_seen = now;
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
            .min_by_key(|(peer, c)| (c.failures, **peer))
            .map(|(peer, _)| *peer)?;
        self.connecting = Some((chosen, now));
        Some(chosen)
    }

    fn finish_attempt(&mut self, peer: PlayerId) {
        self.connecting = self.connecting.filter(|(connecting, _)| *connecting != peer);
    }
}
