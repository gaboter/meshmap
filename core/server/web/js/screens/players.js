// С2 и С2а: отряд, то есть список игроков, и карточка того, кто выбран на карте.
import { post, wish } from '../lib/api.js'
import { ago, duration, name } from '../lib/format.js'
import { change, openTab, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { stage } from '../map/stage.js'
import { Button, Hint, IconButton, Link, Metrics, Search, ServerIcon, Title, Toggle, WavesIcon } from '../ui/controls.js'
import { PaceScreen, paceSummary } from './pace.js'
import { ALIVE, VitalsIcon, WOUNDED } from '../ui/vitals.js'

const ORDER = { server: 1, bluetooth: 2 }
/** Сначала те, кому нужна помощь, в конце те, с кем нет связи. */
const rank = player => (player.way ? (player.vitals.id === WOUNDED ? 0 : ORDER[player.way]) : 3)

export const matches = (text, search) => text.toLowerCase().includes(search.trim().toLowerCase())

export function Squad() {
  const { game } = state
  if (game.solo) return NoSquad()
  if (state.page === 'pace') return PaceScreen()
  const sorted = [...game.players].sort((a, b) => rank(a) - rank(b) || name(a).localeCompare(name(b), 'ru', { numeric: true }))
  const found = sorted.filter(player => matches(name(player), state.search))
  const online = game.players.filter(player => player.way).length
  return [
    Title(game.name, game.players.length ? `${online} из ${game.players.length} на связи` : 'Пока никого нет'),
    Search('Найти игрока', state.search, search => change({ search })),
    h('div', { class: 'scroll fill' }, found.map(Row)),
    Link('Частота обмена', paceSummary(game.pace), () => change({ page: 'pace', selected: null })),
    game.players.length === 0 && Button('Показать код', 'code', () => openTab('server'), { kind: 'main' }),
  ]
}

const NoSquad = () => [
  Title('Отряд', 'Открыта только карта, без отряда'),
  Button('Создать или открыть отряд', 'plus', () => wish(post('/api/squad/leave')).then(() => change({ start: null })), { kind: 'main' }),
]

function Row(player) {
  const { way, weak } = player
  return h('button', { key: player.id, class: `person ${way ? '' : 'lost'} ${state.selected?.player === player.id ? 'on' : ''}`, onClick: () => choose(player) },
    VitalsIcon(player.vitals),
    h('span', { class: 'name' }, name(player)),
    h('span', { class: 'age' }, ago(Date.now() - player.lastHeard)),
    h('span', { class: `way ${weak ? 'weak' : ''}`, title: wayTitle(way) }, way === 'server' ? ServerIcon() : way && WavesIcon()))
}

const wayTitle = way => ({ server: 'Через сервер', bluetooth: 'По Bluetooth' })[way] ?? 'Нет'

async function choose(player) {
  await change({ selected: { player: player.id }, layers: false })
  if (player.place) stage.view.goTo([player.place.lon, player.place.lat])
}

export function PlayerCard(player) {
  const now = Date.now()
  const close = () => change({ selected: null })
  return h('section', { class: 'card', key: 'player' },
    h('div', { class: 'head' }, VitalsIcon(player.vitals),
      h('div', { class: 'words' }, h('h2', null, name(player)),
        player.vitals.id !== ALIVE && player.vitalsSince && Hint(`${player.vitals.title} · ${duration(now - player.vitalsSince)}`)),
      player.place && IconButton('locate', 'Показать на карте', () => stage.view.goTo([player.place.lon, player.place.lat])),
      IconButton('close', 'Закрыть', close)),
    Metrics([
      ['Связь была', ago(now - player.lastHeard)],
      ['Связь', wayTitle(player.way)],
      player.place ? ['Точность GPS', `${Math.round(player.accuracy)} м`] : ['GPS', 'Места ещё нет'],
    ]),
    Toggle('След', player.trailOn, on => wish(post('/api/game', { type: 'watchTrail', player: player.id, on })), { low: true }),
    Link('История движения', null, () => openTab('history', { selected: { player: player.id } }), { low: true }))
}

