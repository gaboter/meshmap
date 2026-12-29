use meshmap_proto::Position;

/// Решает, когда новую точку стоит отправлять.
///
/// Соседи и сами могут прикинуть, где человек, по его скорости и курсу. Поэтому
/// отправляем, только если настоящее место заметно разошлось с этой догадкой. Стоящий
/// человек почти не тратит эфир. Куда он смотрит, узнаётся с очередным сообщением: ради поворота
/// головы отдельное не шлём.
#[derive(Debug, Default)]
pub(crate) struct Tracker {
    last: Option<(Position, u64)>,
}

impl Tracker {
    const MIN_PAUSE_MS: u64 = 5_000;
    const MAX_PAUSE_MS: u64 = 30_000;
    const MAX_ERROR_M: f64 = 10.0;

    pub fn accept(&mut self, position: Position, now_ms: u64) -> bool {
        let due = match &self.last {
            None => true,
            Some((last, sent_at)) => {
                let elapsed = now_ms.saturating_sub(*sent_at);
                let guess = last.course.map_or(last.point, |course| last.point.shifted(course, last.speed * elapsed as f64 / 1000.0));
                let error = guess.distance_m(&position.point);
                elapsed >= Self::MAX_PAUSE_MS || (elapsed >= Self::MIN_PAUSE_MS && error > Self::MAX_ERROR_M)
            }
        };
        if due {
            self.last = Some((position.as_heard(), now_ms));
        }
        due
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshmap_proto::GeoPoint;

    fn walk(speed: f64, course: f64, steps: u64) -> usize {
        let mut tracker = Tracker::default();
        let start = GeoPoint { lat: 60.0, lon: 30.0 };
        (0..steps)
            .filter(|step| {
                let point = start.shifted(course, speed * *step as f64);
                // Всё время вертит головой.
                let heading = Some((step * 40) as f64);
                tracker.accept(Position { point, heading, course: Some(course), speed, accuracy: 5.0 }, step * 1000)
            })
            .count()
    }

    #[test]
    fn standing_and_straight_walking_are_cheap() {
        assert_eq!(walk(0.0, 0.0, 300), 10);
        for course in 0..360 {
            assert_eq!(walk(1.5, f64::from(course), 300), 10, "курс {course}");
        }
    }
}
