//! Мои кнопки состояния. Набор один на все отряды и хранится на телефоне.

use meshmap_proto::{Look, VitalsId};
use serde::{Deserialize, Serialize};

use crate::api::PaintType;
use crate::game::trim;
use crate::snapshot::VitalsSnapshot;

/// «Жив», «Ранен» и «Мёртв», пока их никто не переделал.
pub fn standard_vitals() -> impl Iterator<Item = VitalsSnapshot> {
    VitalsId::STANDARD.into_iter().filter_map(|id| Some(VitalsSnapshot::new(id, Look::standard(id)?)))
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
struct Button {
    #[serde(flatten)]
    vitals: VitalsSnapshot,
    /// Убрана с экрана. Вид остаётся: по нему красятся старые треки, а стандартную кнопку можно вернуть.
    removed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub(crate) struct Buttons(Vec<Button>);

impl Default for Buttons {
    fn default() -> Self {
        Self(standard_vitals().map(|vitals| Button { vitals, removed: false }).collect())
    }
}

impl Buttons {
    pub fn load(saved: Option<&str>) -> Self {
        saved.and_then(|json| serde_json::from_str(json).ok()).unwrap_or_default()
    }

    /// Кнопки по порядку, как они стоят на карте.
    pub fn shown(&self) -> Vec<VitalsSnapshot> {
        self.pick(|button| !button.removed)
    }

    /// Стандартные, которые убраны. Их можно вернуть.
    pub fn restorable(&self) -> Vec<VitalsSnapshot> {
        self.pick(|button| button.removed && VitalsId::STANDARD.contains(&VitalsId(button.vitals.id)))
    }

    /// Все состояния, какие когда-либо были.
    pub fn all(&self) -> Vec<VitalsSnapshot> {
        self.pick(|_| true)
    }

    pub fn has(&self, id: VitalsId) -> bool {
        self.0.iter().any(|button| button.vitals.id == id.0 && !button.removed)
    }

    pub fn look(&self, id: VitalsId) -> Option<Look> {
        self.0.iter().find(|button| button.vitals.id == id.0).map(|button| button.vitals.look())
    }

    /// `id`: какую кнопку изменить. `None`: добавить новую в конец.
    pub fn put(&mut self, id: Option<VitalsId>, title: &str, sign: u8, paint: PaintType) {
        // Номера только растут: по старому номеру в чужих следах и моих треках узнают прежнее состояние.
        let id = id.map_or_else(|| self.0.iter().map(|button| button.vitals.id).max().map_or(0, |last| last + 1), |id| id.0);
        let vitals = VitalsSnapshot { id, title: trim(title, Look::MAX_TITLE_BYTES), sign, paint };
        match self.0.iter_mut().find(|button| button.vitals.id == id) {
            Some(button) => button.vitals = vitals,
            None => self.0.push(Button { vitals, removed: false }),
        }
    }

    pub fn show(&mut self, id: VitalsId, shown: bool) {
        self.0.iter_mut().filter(|button| button.vitals.id == id.0).for_each(|button| button.removed = !shown);
    }

    fn pick(&self, fits: impl Fn(&Button) -> bool) -> Vec<VitalsSnapshot> {
        self.0.iter().filter(|button| fits(button)).map(|button| button.vitals.clone()).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const BLUE: PaintType = PaintType::Ready { number: 6 };

    #[test]
    fn removed_button_keeps_its_look_and_number() {
        let mut buttons = Buttons::default();
        buttons.put(None, "Отдых", 3, BLUE);
        buttons.show(VitalsId(3), false);
        buttons.put(None, "Зарядка", 12, BLUE);
        assert_eq!(buttons.shown().iter().map(|vitals| vitals.id).collect::<Vec<_>>(), [0, 1, 2, 4]);
        assert_eq!(buttons.look(VitalsId(3)).unwrap().title, "Отдых");
        assert!(buttons.restorable().is_empty(), "свою кнопку вернуть нельзя");
        assert_eq!(Buttons::load(serde_json::to_string(&buttons).ok().as_deref()), buttons);
    }

    #[test]
    fn standard_button_comes_back_as_it_was() {
        let mut buttons = Buttons::default();
        buttons.put(Some(VitalsId::WOUNDED), "Нужен медик", 2, BLUE);
        buttons.show(VitalsId::WOUNDED, false);
        assert_eq!(buttons.restorable()[0].title, "Нужен медик");
        buttons.show(VitalsId::WOUNDED, true);
        assert_eq!(buttons.shown()[1].title, "Нужен медик");
    }

    #[test]
    fn broken_settings_give_the_usual_buttons() {
        assert_eq!(Buttons::load(Some("[1]")), Buttons::default());
    }
}
