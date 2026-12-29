use meshmap_proto::{Pace, Position};

/// Решает, когда новую точку стоит отправлять.
///
/// Соседи и сами могут прикинуть, где человек, по его скорости и курсу. Поэтому
/// отправляем, только если настоящее место заметно разошлось с этой догадкой. Стоящий
/// человек почти не тратит эфир. Что значит «заметно» и как часто можно, говорит [`Pace`].
#[derive(Debug, Default)]
pub(crate) struct Tracker {
    last: Option<(Position, u64)>,
}

impl Tracker {
    pub fn accept(&mut self, position: Position, pace: Pace, now_ms: u64) -> bool {
        let due = match &self.last {
            None => true,
            Some((last, sent_at)) => {
                let elapsed = now_ms.saturating_sub(*sent_at);
                let guess = last.course.map_or(last.point, |course| last.point.shifted(course, last.speed * elapsed as f64 / 1000.0));
                let error = guess.distance_m(&position.point);
                let passed = |secs: u16| elapsed >= u64::from(secs) * 1_000;
                passed(pace.every_secs) || (passed(pace.pause_secs) && error > f64::from(pace.drift_m))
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
                tracker.accept(Position { point, course: Some(course), speed, accuracy: 5.0 }, Pace::default(), step * 1000)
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

    /// Через сколько секунд после первого места уйдёт второе, если пойти не туда, куда шёл.
    fn turn_is_told_after(pace: Pace) -> u64 {
        let mut tracker = Tracker::default();
        let start = GeoPoint { lat: 60.0, lon: 30.0 };
        let mut moves = |step: u64| {
            let point = start.shifted(180.0, 1.5 * step as f64);
            tracker.accept(Position { point, course: Some(0.0), speed: 1.5, accuracy: 5.0 }, pace, step * 1000)
        };
        assert!(moves(0));
        (1..).find(|step| moves(*step)).unwrap()
    }

    #[test]
    fn squad_decides_how_soon_a_turn_is_told() {
        // Расчёт и настоящее место расходятся на 3 м за секунду.
        let usual = Pace::default();
        assert_eq!(turn_is_told_after(usual), 5);
        assert_eq!(turn_is_told_after(Pace { drift_m: 20, ..usual }), 7);
        assert_eq!(turn_is_told_after(Pace { drift_m: 5, pause_secs: 1, ..usual }), 2);
        assert_eq!(turn_is_told_after(Pace { drift_m: 3, pause_secs: 15, ..usual }), 15);
    }
}
