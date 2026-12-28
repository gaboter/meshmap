// С1, С1а, С1б: ещё нет отряда.
import { post, wish } from '../lib/api.js'
import { days } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Back, Button, Field, Hint, Link } from '../ui/controls.js'
import { HelpButton } from './help.js'
import { Invitation } from './link.js'

const draft = { name: '', computer: null }

export function Start() {
  const screens = { new: NewSquad, games: Games }
  const Screen = screens[state.start]
  return h('div', { class: 'scrim', key: 'start' },
    h('div', { class: `start ${Screen ? 'one' : ''}` },
      h('img', { class: 'logo', src: '/logo/lockup.svg', alt: 'meshmap' }),
      h('div', { class: 'cards' }, Screen ? Screen() : [HaveSquad(), Choice()])),
    HelpButton())
}

const HaveSquad = () =>
  h('section', { class: 'card', key: 'have' },
    h('h2', null, 'Отряд уже есть'),
    state.server.reach !== 'onlyHere' && h('p', null, 'На телефоне игрока откройте Настройки → Отряд → Сервер или пришлите ему ссылку.'),
    Invitation(280))

const Choice = () =>
  h('section', { class: 'card', key: 'choice' },
    h('h2', null, 'Новый отряд'),
    h('p', null, 'Сразу запустится сервер и появится код для телефонов.'),
    Button('Создать отряд', 'plus', () => change({ start: 'new' }), { kind: 'main' }),
    state.program.games.length > 0 && Button('Мои отряды', 'history', () => change({ start: 'games' })),
    Button('Только карта', 'map', () => enter('solo', {}, 'maps')))

/** После входа открывается сервер с кодом, а для одной карты сразу карты. */
async function enter(way, what, tab = 'server') {
  change({ busy: true })
  if (await wish(post(`/api/squad/${way}`, what))) change({ start: null, tab, page: null, selected: null, search: '' })
  change({ busy: false })
}

function NewSquad() {
  const computer = draft.computer ?? state.program.callsign
  const ready = draft.name.trim() && computer.trim() && !state.busy
  const create = () => ready && enter('create', { name: draft.name, computer })
  const write = field => value => {
    draft[field] = value
    change({})
  }
  return h('section', { class: 'card', key: 'new' },
    Back('Новый отряд', () => change({ start: null })),
    Field('Название', draft.name, write('name'), { autofocus: true, onEnter: create, limit: 40 }),
    Field('Имя компьютера в отряде', computer, write('computer'), { onEnter: create, limit: 20 }),
    Button('Создать отряд', 'done', create, { kind: 'main', disabled: !ready }),
    Hint('Сервер запустится сразу.'))
}

const Games = () =>
  h('section', { class: 'card', key: 'games' },
    Back('Мои отряды', () => change({ start: null })),
    h('p', null, 'Откройте отряд, и его сервер запустится снова.'),
    h('div', { class: 'scroll', style: 'max-height:50vh' },
      state.program.games.map(game =>
        h('div', { key: game.id }, Link(game.name, note(game), () => (game.canResume ? enter('open', { game: game.id }) : null))))))

const note = game => (game.canResume ? days(game.openedAt, Date.now()) : `${days(game.openedAt, game.endsAt)}, больше не действует`)
