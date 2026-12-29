// Частота обмена: когда телефоны отряда шлют место. Те же слова и ступени, что в телефоне: PaceScreen.kt.
import { post, wish } from '../lib/api.js'
import { ago } from '../lib/format.js'
import { change, state, tell } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Back, Button, Hint, Steps } from '../ui/controls.js'

const pause = seconds => (seconds < 60 ? `${seconds} с` : `${seconds / 60} мин`)

const SLIDERS = [
  { field: 'everySecs', steps: [15, 20, 25, 30, 60, 120, 300], label: pause,
    title: 'Отправлять место бойца раз в', note: 'Чаще: карта живее, но больше расход батареи' },
  { field: 'driftM', steps: [3, 5, 7, 10, 15, 20, 30], label: meters => `${meters} м`,
    title: 'Отправлять раньше, если переместился больше на', note: 'Свернул или остановился, а на карте идёт прямо' },
  { field: 'pauseSecs', steps: [1, 2, 3, 5, 7, 10, 15], label: pause,
    title: ['Отправлять ', h('b', null, 'не'), ' чаще, чем раз в'], note: 'Реже: повороты на карте видны с опозданием' },
]

/** Одной строкой: «Место бойца раз в 5–30 с». */
export function paceSummary({ rule: { everySecs, pauseSecs } }) {
  const most = pause(everySecs)
  if (pauseSecs === everySecs) return `Место бойца раз в ${most}`
  return `Место бойца раз в ${everySecs < 60 ? `${pauseSecs}–` : `${pause(pauseSecs)} – `}${most}`
}

/** Кто и когда задал частоту. Пустая строка: её ещё не меняли. */
function author({ pace, me }) {
  if (pace.setBy == null) return ''
  const age = Date.now() - pace.setAt
  return `${pace.setBy === me ? 'Задал сервер' : 'Задал капитан'}, ${age < 60_000 ? 'только что' : ago(age)}`
}

export function PaceScreen() {
  const { game: { pace, ...game }, paceDraft } = state
  // Пока правили, новую частоту мог раздать капитан. Тогда правка начинается с неё.
  const rule = paceDraft?.over === pace.setAt ? paceDraft.rule : pace.rule
  const changed = SLIDERS.some(({ field }) => rule[field] !== pace.rule[field])
  const set = (field, value) => change({ paceDraft: { over: pace.setAt, rule: { ...rule, [field]: value } } })
  const who = author({ pace, me: game.me })
  return [
    Back('Частота обмена', () => change({ page: null, paceDraft: null })),
    who && h('p', { class: 'who' }, who),
    h('div', { class: 'scroll' },
      SLIDERS.map(({ field, steps, label, title, note }) =>
        h('div', { class: 'block', key: field }, Hint(title), Steps(steps, rule[field], value => set(field, value), label), h('p', { class: 'remark' }, note))),
      Button('Применить всем', 'share', () => apply(rule), { kind: 'main', disabled: !changed })),
  ]
}

async function apply(pace) {
  const { players } = state.game
  const reach = `${players.filter(player => player.way).length} из ${players.length}`
  if (await wish(post('/api/game', { type: 'setPace', pace }))) tell(`Отправлено, на связи ${reach}`)
}
