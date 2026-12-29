use std::collections::VecDeque;

use meshmap_proto::{GeoPoint, Stamp, VitalsId};

#[derive(Debug, Clone, Copy, PartialEq)]
struct TrailPoint {
    point: GeoPoint,
    stamp: Stamp,
    /// Каким человек дошёл до этой точки.
    vitals: VitalsId,
    /// Перед этой точкой связи не было.
    lost: bool,
}

/// Кусок следа, пройденный без разрывов связи в одном состоянии. Точка бывает одна только
/// в последнем куске: линия от неё к самому человеку ещё впереди.
#[derive(Debug, Clone, PartialEq)]
pub struct TrailPiece {
    pub vitals: VitalsId,
    pub points: Vec<GeoPoint>,
}

/// Последние точки игрока.
#[derive(Debug)]
pub struct Trail {
    points: VecDeque<TrailPoint>,
    /// Нынешнее состояние и когда оно началось.
    status: (VitalsId, Stamp),
}

impl Default for Trail {
    fn default() -> Self {
        Self { points: VecDeque::new(), status: (VitalsId::ALIVE, Stamp::default()) }
    }
}

impl Trail {
    const CAPACITY: usize = 200;
    /// Свой след подробнее чужих: его точки не нужно передавать.
    const MY_CAPACITY: usize = 1000;
    /// На свой след место попадает каждую секунду. Дыра длиннее значит, что GPS молчал.
    const MY_GAP_SECS: u32 = 75;
    /// Точку на прямой выбрасываем, если без неё путь короче не больше чем на столько.
    const STRAIGHT_M: f64 = 0.3;
    /// Прямую не вытягиваем дольше этого, иначе плавный поворот превратится в угол.
    const STRAIGHT_SECS: u32 = 30;

    /// Место, которое игрок сообщил сам. Если он молчал дольше `max_gap` секунд, связи не было
    /// и где он шёл, неизвестно.
    pub fn push(&mut self, point: GeoPoint, stamp: Stamp, max_gap: u32) {
        self.add(point, stamp, max_gap, Self::CAPACITY);
    }

    /// Очередное место на моём пути. `true`, если след вырос. Сдвиг меньше [min_step] метров
    /// может оказаться дрожанием GPS.
    pub fn walk(&mut self, point: GeoPoint, stamp: Stamp, min_step: f64) -> bool {
        if let Some(last) = self.points.back_mut().filter(|last| last.point.distance_m(&point) < min_step) {
            // Стою на месте. Связь при этом есть, и следующий шаг продолжит тот же кусок.
            last.stamp = stamp;
            return false;
        }
        if self.goes_straight(point, stamp) {
            self.points.pop_back();
        }
        self.add(point, stamp, Self::MY_GAP_SECS, Self::MY_CAPACITY);
        true
    }

    /// Последняя точка лежит на прямой между предпоследней и новой.
    fn goes_straight(&self, next: GeoPoint, stamp: Stamp) -> bool {
        let mut recent = self.points.iter().rev();
        let (Some(last), Some(before)) = (recent.next(), recent.next()) else { return false };
        let detour = before.point.distance_m(&last.point) + last.point.distance_m(&next) - before.point.distance_m(&next);
        last.vitals == self.status.0
            && last.vitals == before.vitals
            && stamp.since(before.stamp) <= Self::STRAIGHT_SECS
            && detour < Self::STRAIGHT_M
    }

    fn add(&mut self, point: GeoPoint, stamp: Stamp, max_gap: u32, capacity: usize) {
        if self.points.len() == capacity {
            self.points.pop_front();
        }
        let (vitals, since) = self.status;
        let vitals = match self.points.back() {
            Some(last) if stamp < since => last.vitals,
            _ => vitals,
        };
        let lost = self.points.back().is_some_and(|last| stamp.since(last.stamp) > max_gap);
        self.points.push_back(TrailPoint { point, stamp, vitals, lost });
    }

    /// Состояние сменилось. Пройденное раньше остаётся прежним. Место могло прийти раньше новости
    /// о состоянии, поэтому точки, пройденные уже после смены, меняются.
    pub fn status_changed(&mut self, vitals: VitalsId, since: Stamp) {
        if self.status != (vitals, since) {
            self.status = (vitals, since);
            self.points.iter_mut().rev().take_while(|point| point.stamp > since).for_each(|point| point.vitals = vitals);
        }
    }

    pub fn pieces(&self) -> Vec<TrailPiece> {
        let mut pieces: Vec<TrailPiece> = Vec::new();
        let mut previous: Option<&TrailPoint> = None;
        for next in &self.points {
            let last = previous.filter(|_| !next.lost);
            match (pieces.last_mut(), last) {
                (Some(piece), Some(_)) if piece.vitals == next.vitals => piece.points.push(next.point),
                // Новый цвет начинается с последней прежней точки, иначе в следе будет дыра.
                (_, Some(last)) => pieces.push(TrailPiece { vitals: next.vitals, points: vec![last.point, next.point] }),
                _ => pieces.push(TrailPiece { vitals: next.vitals, points: vec![next.point] }),
            }
            previous = Some(next);
        }
        let newest = pieces.pop();
        pieces.retain(|piece| piece.points.len() > 1);
        pieces.extend(newest);
        pieces
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const HOME: GeoPoint = GeoPoint { lat: 60.0, lon: 30.0 };

    fn shape(trail: &Trail) -> Vec<(VitalsId, usize)> {
        trail.pieces().iter().map(|piece| (piece.vitals, piece.points.len())).collect()
    }

    fn walk(trail: &mut Trail, secs: &[u32]) {
        secs.iter().for_each(|secs| trail.push(HOME, Stamp::from_secs(*secs), 75));
    }

    #[test]
    fn trail_breaks_where_connection_was_lost() {
        let mut trail = Trail::default();
        walk(&mut trail, &[0, 30, 60, 600, 630]);
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 3), (VitalsId::ALIVE, 2)]);
    }

    #[test]
    fn my_trail_follows_every_step_but_keeps_only_the_turns() {
        let mut trail = Trail::default();
        let corner = HOME.shifted(0.0, 15.0);
        let steps = (0..=5).map(|step| HOME.shifted(0.0, 3.0 * step as f64)).chain((1..=5).map(|step| corner.shifted(90.0, 3.0 * step as f64)));
        for (secs, point) in steps.enumerate() {
            assert!(trail.walk(point, Stamp::from_secs(2 * secs as u32), 2.0));
            assert_eq!(trail.pieces().last().unwrap().points.last(), Some(&point));
        }
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 3)]);
    }

    #[test]
    fn standing_still_neither_draws_nor_breaks_my_trail() {
        let mut trail = Trail::default();
        for secs in 0..200 {
            assert_eq!(trail.walk(HOME.shifted(90.0, (secs % 2) as f64), Stamp::from_secs(secs), 5.0), secs == 0);
        }
        assert!(trail.walk(HOME.shifted(0.0, 10.0), Stamp::from_secs(200), 5.0));
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 2)]);
    }

    #[test]
    fn new_status_colours_only_the_steps_after_it() {
        let mut trail = Trail::default();
        walk(&mut trail, &[0, 10, 20]);
        trail.status_changed(VitalsId::WOUNDED, Stamp::from_secs(20));
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 3)]);
        walk(&mut trail, &[30, 40]);
        trail.status_changed(VitalsId::ALIVE, Stamp::from_secs(45));
        walk(&mut trail, &[50]);
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 3), (VitalsId::WOUNDED, 3), (VitalsId::ALIVE, 2)]);
    }

    #[test]
    fn late_news_about_status_repaints_steps_made_after_it() {
        let mut trail = Trail::default();
        walk(&mut trail, &[0, 10, 20, 30]);
        trail.status_changed(VitalsId::DEAD, Stamp::from_secs(15));
        assert_eq!(shape(&trail), [(VitalsId::ALIVE, 2), (VitalsId::DEAD, 3)]);
    }
}
