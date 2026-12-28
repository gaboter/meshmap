use meshmap_mesh::{Delay, Millis};
use meshmap_proto::PlayerId;

use crate::wire::MAX_WINDOW;

/// Часть приходит быстрее: можно просить больше сразу.
const FAST: Millis = 550;
/// Дольше этого координаты начали бы заметно отставать: они стоят в той же очереди Bluetooth за частями карты.
const SLOW: Millis = 750;
/// Сосед давно не повторял просьбу: часть ему больше не нужна.
const RELAY_FOR: Millis = 15_000;

/// Сколько частей просить у этого соседа сразу. Окно общее для всех карт и всех, кто просит через меня.
#[derive(Debug, Clone, Copy)]
pub(crate) struct Route {
    delay: Delay,
    window: f64,
}

impl Default for Route {
    fn default() -> Self {
        Self { delay: Delay::default(), window: 2.0 }
    }
}

impl Route {
    pub fn window(&self) -> usize {
        self.window as usize
    }

    pub fn patience(&self) -> Millis {
        self.delay.patience()
    }

    pub fn missed(&mut self) {
        self.delay.missed();
        self.window = 1.0;
    }

    /// `hops`: сколько соединений прошла часть. В очереди каждого она ждала только свою долю.
    fn answered(&mut self, delay: Millis, hops: Millis) {
        self.delay.measured(delay);
        let delay = delay / hops;
        if delay < FAST {
            self.window = (self.window + 1.0 / self.window).min(MAX_WINDOW as f64);
        } else if delay > SLOW {
            self.window = (self.window - 0.5).max(1.0);
        }
    }
}

/// Часть, которую надо достать у соседа.
#[derive(Debug)]
pub(crate) struct Ask {
    pub part: u32,
    /// У кого и когда попросили.
    pub sent: Option<(PlayerId, Millis)>,
    /// Просили уже не раз. На какую из просьб пришёл ответ, не узнать, поэтому задержку по нему не меряем.
    repeated: bool,
    /// Нужна мне самому.
    pub mine: bool,
    /// Кому переслать и когда он просил в последний раз.
    waiters: Vec<(PlayerId, Millis)>,
}

impl Ask {
    /// Часть ждёт этот сосед. Значит, у него самого её нет.
    pub fn is_for(&self, peer: PlayerId) -> bool {
        self.waiters.iter().any(|(waiter, _)| *waiter == peer)
    }

    pub fn into_waiters(self) -> impl Iterator<Item = PlayerId> {
        self.waiters.into_iter().map(|(peer, _)| peer)
    }
}

/// Просьбы об одной карте, первые впереди.
#[derive(Debug, Default)]
pub(crate) struct Asks(Vec<Ask>);

impl Asks {
    pub fn iter(&self) -> impl Iterator<Item = &Ask> {
        self.0.iter()
    }

    pub fn iter_mut(&mut self) -> impl Iterator<Item = &mut Ask> {
        self.0.iter_mut()
    }

    /// Добирает свои просьбы до `window`.
    pub fn want(&mut self, missing: impl Iterator<Item = u32>, window: usize) {
        let mut room = window.saturating_sub(self.0.iter().filter(|ask| ask.mine).count());
        for part in missing {
            if room == 0 {
                return;
            }
            let ask = self.entry(part);
            if !ask.mine {
                ask.mine = true;
                room -= 1;
            }
        }
    }

    pub fn relay(&mut self, part: u32, to: PlayerId, now: Millis) {
        if self.0.iter().filter(|ask| ask.is_for(to)).count() >= MAX_WINDOW {
            return;
        }
        let ask = self.entry(part);
        ask.waiters.retain(|(peer, _)| *peer != to);
        ask.waiters.push((to, now));
    }

    /// Часть пришла. `None`: её не просили или уже получили.
    pub fn answered(&mut self, part: u32, from: PlayerId, hops: Millis, route: &mut Route, now: Millis) -> Option<Ask> {
        let ask = self.0.remove(self.0.iter().position(|ask| ask.part == part)?);
        if let Some((_, at)) = ask.sent.filter(|(peer, _)| *peer == from && !ask.repeated) {
            route.answered(now.saturating_sub(at), hops);
        }
        Some(ask)
    }

    /// Просьбы, на которые не ответили, пойдут заново. Возвращает тех, кто не ответил.
    pub fn expire(&mut self, linked: impl Fn(PlayerId) -> bool, patience: impl Fn(PlayerId) -> Millis, now: Millis) -> Vec<PlayerId> {
        let mut silent = Vec::new();
        for ask in &mut self.0 {
            ask.waiters.retain(|(peer, at)| linked(*peer) && now.saturating_sub(*at) < RELAY_FOR);
            let Some((peer, at)) = ask.sent else { continue };
            let late = linked(peer) && now.saturating_sub(at) >= patience(peer);
            if late && !silent.contains(&peer) {
                silent.push(peer);
            }
            if late || !linked(peer) {
                ask.sent = None;
                ask.repeated = true;
            }
        }
        self.0.retain(|ask| ask.mine || !ask.waiters.is_empty());
        silent
    }

    /// Мне карта больше не нужна. Для других части достаём по-прежнему.
    pub fn drop_mine(&mut self) {
        self.0.iter_mut().for_each(|ask| ask.mine = false);
        self.0.retain(|ask| !ask.waiters.is_empty());
    }

    fn entry(&mut self, part: u32) -> &mut Ask {
        let index = self.0.iter().position(|ask| ask.part == part).unwrap_or_else(|| {
            self.0.push(Ask { part, sent: None, repeated: false, mine: false, waiters: Vec::new() });
            self.0.len() - 1
        });
        &mut self.0[index]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn window_follows_the_speed_of_the_link() {
        let mut route = Route::default();
        (0..200).for_each(|_| route.answered(100, 1));
        assert_eq!(route.window(), MAX_WINDOW);
        (0..40).for_each(|_| route.answered(1_000, 2));
        assert_eq!(route.window(), MAX_WINDOW, "через соседа вдвое дольше");
        (0..40).for_each(|_| route.answered(1_000, 1));
        assert_eq!(route.window(), 1);
    }

    #[test]
    fn repeated_ask_is_not_measured() {
        const PEER: PlayerId = PlayerId(5);
        let (mut asks, mut route) = (Asks::default(), Route::default());
        asks.want(0.., 1);
        asks.0[0].sent = Some((PEER, 0));
        assert_eq!(asks.expire(|_| true, |_| 8_000, 8_000), [PEER]);
        asks.0[0].sent = Some((PEER, 8_000));
        assert!(asks.answered(0, PEER, 1, &mut route, 8_010).is_some());
        assert_eq!(route.patience(), Route::default().patience());
        assert!(asks.answered(0, PEER, 1, &mut route, 8_020).is_none(), "второй раз часть не нужна");
    }

    /// Иначе у того, кто однажды просил часть, её никогда не спросить, даже когда она у него уже есть.
    #[test]
    fn neighbour_who_stopped_asking_is_forgotten() {
        const PEER: PlayerId = PlayerId(5);
        let mut asks = Asks::default();
        asks.want(0.., 1);
        asks.relay(0, PEER, 0);
        asks.relay(0, PEER, 10_000);
        asks.expire(|_| true, |_| 8_000, RELAY_FOR);
        assert!(asks.0[0].is_for(PEER), "просьбу повторили");
        asks.expire(|_| true, |_| 8_000, 10_000 + RELAY_FOR);
        assert!(asks.0[0].mine && !asks.0[0].is_for(PEER));
    }
}
