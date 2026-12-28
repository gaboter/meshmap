// С8–С8в: где кто был.
import { day, duration, length, plural, time } from '../lib/format.js'
import { change, openTab, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { playback, SPANS, SPEEDS } from '../history/playback.js'
import { Scale } from '../history/scale.js'
import { stage } from '../map/stage.js'
import { fromPlane } from '../lib/geo.js'
import { Button, Hint, IconButton, Metrics, Search, Title, Toggle } from '../ui/controls.js'
import { ALIVE, VitalsIcon } from '../ui/vitals.js'
import { matches } from './players.js'

/** С этого размера отряда важно, сколько в нём людей. */
const BIG_SQUAD = 20

export const isEmpty = () => playback.day?.isEmpty !== false

export function History() {
  const { walkers, hidden, start } = playback
  const count = walkers.length > BIG_SQUAD ? `, ${plural(walkers.length, 'игрок', 'игрока', 'игроков')}` : ''
  const title = Title('История', start ? `${state.game.name}${count}, ${day(start)}` : state.game.name)
  if (!playback.day) return title
  const search = Search('Найти игрока', state.search, search => change({ search }))
  if (isEmpty()) return [title, search, Hint('За этот день данных нет. История пишется, пока сервер запущен.')]
  const allHidden = walkers.every(walker => hidden.has(walker.id) || !walker.track)
  const turnAll = () => playback.set({ hidden: new Set(allHidden ? [] : walkers.map(walker => walker.id)) })
  return [
    title,
    search,
    Hint('Длина следа'),
    h('div', { class: 'options' }, SPANS.map(([text, span]) =>
      Button(text, null, () => playback.set({ span }), { kind: playback.span === span ? 'main' : '', more: 'low' }))),
    h('div', { class: 'list-head' }, 'Игроки', h('button', { onClick: turnAll }, allHidden ? 'Показать всех' : 'Скрыть всех')),
    h('div', { class: 'scroll fill' }, walkers.filter(walker => matches(walker.name, state.search)).map(Row)),
  ]
}

function Row(walker) {
  const shown = !!walker.track && !playback.hidden.has(walker.id)
  return h('div', { key: walker.id, class: `person shown-row ${shown ? '' : 'hidden'} ${state.selected?.player === walker.id ? 'on' : ''}` },
    h('button', { class: 'open', onClick: () => choose(walker) }, VitalsIcon(walker.vitalsAt(playback.at).vitals), h('span', { class: 'name' }, walker.name),
      h('span', { class: 'age' }, walker.track ? length(walker.path) : 'Нет данных')),
    IconButton(shown ? 'eye' : 'eye-off', `${shown ? 'Скрыть' : 'Показать'} ${walker.name}`, () => playback.setHidden(walker.id, shown), { kind: 'plain', disabled: !walker.track }))
}

async function choose(walker) {
  if (walker.track) playback.setHidden(walker.id, false)
  await change({ selected: { player: walker.id }, layers: false })
  if (!walker.track) return
  const place = walker.at(playback.at) ?? walker.track.place(0)
  stage.view.goTo(fromPlane(place))
}

export function WalkerCard(walker) {
  const { vitals, since } = walker.vitalsAt(playback.at)
  const now = walker.at(playback.at)
  const close = () => {
    playback.set({ only: false, follow: false })
    change({ selected: null })
  }
  return h('section', { class: 'card', key: 'walker' },
    h('div', { class: 'head' }, VitalsIcon(vitals),
      h('div', { class: 'words' }, h('h2', null, walker.name),
        vitals.id !== ALIVE && Hint(`${vitals.title} в ${time(playback.start + since * 1000)}`)),
      IconButton('close', 'Закрыть', close)),
    Metrics([
      ['Путь за день', walker.track ? length(walker.path) : 'Нет данных'],
      ['Скорость', now ? `${Math.round(now.speed * 3.6)} км/ч` : 'Ещё не было'],
      ['Не было связи', walker.silent ? duration(walker.silent * 1000) : 'Был всегда'],
    ]),
    Toggle('Показать только его', playback.only, only => playback.set({ only }), { low: true }),
    Toggle('Держать в центре', playback.follow, follow => playback.set({ follow }), { low: true }))
}

export function TimePanel() {
  const empty = isEmpty()
  const { playing, speed, start } = playback
  const [before, after] = [playback.neighbour(-1), playback.neighbour(1)]
  return h('section', { class: 'card time', key: 'time' },
    h('div', { class: 'controls' },
      h('div', null,
        h('button', { class: 'button low main play', disabled: empty, onClick: () => playback.toggle() }, h('svg', { class: 'icon' }, h('use', { href: `/icons.svg#${playing ? 'pause' : 'play'}` })), playing ? 'Пауза' : 'Пуск'),
        !empty && h('span', { class: 'clock', ref: el => (playback.clock = el) })),
      h('div', null,
        IconButton('back', 'День раньше', () => playback.show(before), { kind: 'large', disabled: before == null }),
        h('span', { class: 'day' }, start && day(start)),
        IconButton('forward', 'День позже', () => playback.show(after), { kind: 'large', disabled: after == null })),
      h('div', null,
        SPEEDS.map(value => h('button', { key: value, class: `button low speed ${speed === value ? 'main' : ''}`, disabled: empty, onClick: () => playback.set({ speed: value }) }, `×${value}`)),
        h('button', { class: 'button low now', onClick: () => openTab('players') }, 'Сейчас'))),
    !empty && Scale())
}
