use std::ops::RangeInclusive;

use crate::{DecodeError, Reader, Writer};

/// Частота обмена: когда телефон рассказывает отряду, где он. Одна на весь отряд.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Pace {
    /// Раз в столько секунд место уходит, даже если боец стоит или идёт прямо.
    pub every_secs: u16,
    /// Раньше срока, если настоящее место разошлось с расчётным больше чем на столько метров.
    pub drift_m: u16,
    /// Но никогда не чаще, чем раз в столько секунд.
    pub pause_secs: u16,
}

impl Default for Pace {
    fn default() -> Self {
        Self { every_secs: 30, drift_m: 10, pause_secs: 5 }
    }
}

impl Pace {
    const EVERY: RangeInclusive<u16> = 15..=300;
    const DRIFT: RangeInclusive<u16> = 3..=30;
    const PAUSE: RangeInclusive<u16> = 1..=15;

    pub fn is_valid(&self) -> bool {
        Self::EVERY.contains(&self.every_secs) && Self::DRIFT.contains(&self.drift_m) && Self::PAUSE.contains(&self.pause_secs)
    }

    /// Место старше этого устарело: новое должно было уже дойти. Полминуты даём сети на пересылку.
    pub fn fresh_secs(&self) -> u32 {
        (u32::from(self.every_secs) + 30).max(60)
    }

    pub fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.u16(self.every_secs).u16(self.drift_m).u16(self.pause_secs);
        out.finish()
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let pace = Self { every_secs: input.u16()?, drift_m: input.u16()?, pause_secs: input.u16()? };
        if pace.is_valid() { Ok(pace) } else { Err(DecodeError::OutOfRange) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pace_survives_encoding() {
        let pace = Pace { every_secs: 300, drift_m: 3, pause_secs: 15 };
        assert_eq!(Pace::decode(&pace.encode()), Ok(pace));
    }

    #[test]
    fn pace_that_would_flood_or_silence_the_squad_is_rejected() {
        let usual = Pace::default();
        for wrong in [Pace { every_secs: 1, ..usual }, Pace { every_secs: 3_600, ..usual }, Pace { drift_m: 0, ..usual }, Pace { pause_secs: 0, ..usual }] {
            assert_eq!(Pace::decode(&wrong.encode()), Err(DecodeError::OutOfRange));
        }
    }
}
