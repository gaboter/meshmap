use crate::Millis;

const FIRST_PATIENCE: Millis = 8_000;
const MIN_PATIENCE: Millis = 2_000;
const MAX_PATIENCE: Millis = 10_000;

/// Сколько ждать ответа соседа, прежде чем считать отправленное потерянным.
///
/// Как в TCP (RFC 6298): сглаженная задержка плюс четыре её разброса.
#[derive(Debug, Clone, Copy, Default)]
pub struct Delay {
    /// Сглаженная задержка и её разброс.
    measured: Option<(Millis, Millis)>,
    /// Сколько раз подряд не дождались. Если задержка выросла резко, без этого мы бы вечно
    /// повторяли раньше, чем приходит ответ, и так её и не измерили.
    missed: u32,
}

impl Delay {
    pub fn measured(&mut self, sample: Millis) {
        self.missed = 0;
        self.measured = Some(match self.measured {
            None => (sample, sample / 2),
            Some((smooth, spread)) => ((smooth * 7 + sample) / 8, (spread * 3 + smooth.abs_diff(sample)) / 4),
        });
    }

    pub fn missed(&mut self) {
        self.missed += 1;
    }

    pub fn patience(&self) -> Millis {
        let calm = self.measured.map_or(FIRST_PATIENCE, |(smooth, spread)| smooth + spread * 4);
        (calm.max(MIN_PATIENCE) << self.missed.min(3)).min(MAX_PATIENCE)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn patience_follows_the_measured_delay() {
        let mut delay = Delay::default();
        assert_eq!(delay.patience(), 8_000);
        (0..20).for_each(|_| delay.measured(100));
        assert_eq!(delay.patience(), MIN_PATIENCE);
        (0..20).for_each(|_| delay.measured(4_000));
        assert!((4_000..6_000).contains(&delay.patience()), "{}", delay.patience());
        delay.measured(60_000);
        assert_eq!(delay.patience(), MAX_PATIENCE);
    }

    #[test]
    fn sudden_slowdown_does_not_cause_endless_repeats() {
        let mut delay = Delay::default();
        (0..20).for_each(|_| delay.measured(100));
        delay.missed();
        assert_eq!(delay.patience(), 4_000);
        (0..5).for_each(|_| delay.missed());
        assert_eq!(delay.patience(), MAX_PATIENCE);
        delay.measured(100);
        assert_eq!(delay.patience(), MIN_PATIENCE);
    }
}
