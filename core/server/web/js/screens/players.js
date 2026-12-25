// С2 и С2а: список игроков и карточка того, кто выбран на карте.
import { post, wish } from '../lib/api.js'
import { age, name } from '../lib/format.js'
import { change, openTab, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { isOld } from '../map/live.js'
import { stage } from '../map/stage.js'
import { Button, Hint, IconButton, Link, Metrics, Search, ServerIcon, Title, Toggle, UnitIcon, vitalsTitle, WavesIcon } from '../ui/controls.js'

const ORDER = { server: 1, bluetooth: 2 }
/** Сначала те, кому нужна помощь, в конце те, с кем нет связи. */
const rank = player => (player.way ? (player.vitals === 'wounded' ? 0 : ORDER[player.way]) : 3)

export const matches = (text, search) => text.toLowerCase().includes(search.trim().toLowerCase())

export function Players() {
  const { game } = state
  if (game.solo) return NoSquad()
  const sorted = [...game.players].sort((a, b) => rank(a) - rank(b) || name(a).localeCompare(name(b), 'ru', { numeric: true }))
  const found = sorted.filter(player => matches(name(player), state.search))
  const online = game.players.filter(player => player.way).length
  return [
    Title(game.name, game.players.length ? `${online} из ${game.players.length} на связи` : 'Пока никого нет'),
    Search('Найти игрока', state.search, search => change({ search })),
    h('div', { class: 'scroll fill' }, found.map(Row)),
    game.players.length === 0 && Button('Показать код', 'code', () => openTab('server'), { kind: 'main' }),
  ]
}

const NoSquad = () => [
  Title('Игроки', 'Открыта только карта, без отряда'),
  Button('Создать или открыть отряд', 'plus', () => wish(post('/api/squad/leave')).then(() => change({ start: null })), { kind: 'main' }),
]

const Sign = player => UnitIcon({ ...player, old: isOld(player, Date.now()) })

function Row(player) {
  const { way, weak } = player
  return h('button', { key: player.id, class: `person ${way ? '' : 'lost'} ${state.selected?.player === player.id ? 'on' : ''}`, onClick: () => choose(player) },
    Sign(player),
    h('span', { class: 'name' }, name(player)),
    h('span', { class: 'age' }, age(Date.now() - player.lastHeard)),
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
    h('div', { class: 'head' }, Sign(player),
      h('div', { class: 'words' }, h('h2', null, name(player)),
        player.vitals !== 'alive' && player.vitalsSince && Hint(`${vitalsTitle(player.vitals)} ${age(now - player.vitalsSince)} назад`)),
      player.place && IconButton('locate', 'Показать на карте', () => stage.view.goTo([player.place.lon, player.place.lat])),
      IconButton('close', 'Закрыть', close)),
    Metrics([
      ['Данные', `${age(now - (player.placeAt ?? player.lastHeard))} назад`],
      ['Связь', wayTitle(player.way)],
      player.place ? ['Точность GPS', `${Math.round(player.accuracy)} м`] : ['GPS', 'Места ещё нет'],
    ]),
    Toggle('След', player.trailOn, on => wish(post('/api/game', { type: 'watchTrail', player: player.id, on })), { low: true }),
    Link('История движения', null, () => openTab('history', { selected: { player: player.id } }), { low: true }))
}

