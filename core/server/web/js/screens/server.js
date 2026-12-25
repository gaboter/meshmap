// С5–С6в: сервер, код и ссылка.
import { post, wish } from '../lib/api.js'
import { duration, size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Button, Hint, Link, Metrics, Space, Title, Toggle } from '../ui/controls.js'
import { Invitation } from './link.js'
import { Tunnel } from './tunnel.js'

export function Server() {
  if (state.game.solo) return Alone()
  if (state.page === 'tunnel') return Tunnel()
  if (!state.server.running) return Stopped()
  return state.game.players.length ? Working() : Waiting()
}

const Alone = () => [
  Title('Сервер', 'Серверу нужен отряд'),
  Button('Создать или открыть отряд', 'plus', () => wish(post('/api/squad/leave')), { kind: 'main' }),
]

const access = () => {
  const { phase } = state.tunnel
  return { off: 'Выключен, подключатся только в этом Wi-Fi', working: 'Включён', broken: 'Прервался', badKey: 'Ключ не подошёл' }[phase] ?? 'Подключаем'
}
const AccessRow = () => Link('Доступ по ссылке', access(), () => change({ page: 'tunnel' }))
const StopButton = () => Button('Остановить сервер', 'close', () => change({ dialog: 'stop' }), { kind: 'danger' })

/** Сервер только что запустился, телефонов ещё не было. */
const Waiting = () => {
  const useful = state.server.reach !== 'onlyHere'
  return [
    Title('Сервер работает'),
    h('div', { class: 'scroll fill' },
      useful && Hint('Наведите телефон на код. Хватит одного, остальным подключение придёт через Bluetooth.'),
      Invitation(Math.min(innerWidth <= 1500 ? 320 : 368, innerHeight - 400)),
      useful && Hint('Код и ссылка пускают в отряд. Присылайте их только своим.'),
      AccessRow()),
    Hint('Вкладку можно закрыть, сервер продолжит работать.'),
    StopButton(),
  ]
}

const Working = () => {
  const { server, game } = state
  return [
    server.linkChanged
      ? [Title('Ссылка изменилась'), h('p', { class: 'hint' }, 'Пришлите новую одному игроку, остальным она придёт через Bluetooth. В этом Wi-Fi телефоны подключатся сами.')]
      : Title('Сервер работает', `${game.name}, ${duration(Date.now() - server.startedAt)}`),
    h('div', { class: 'scroll fill' },
      Invitation(240),
      AccessRow(),
      Metrics([
        ['Телефонов подключено', server.phones],
        ['Отправлено', size(server.sent)],
        ['Принято', size(server.received)],
        ['Адрес в Wi-Fi', server.localAddress?.replace(/:47800$/, '') ?? 'Нет сети'],
      ]),
      Switches()),
    StopButton(),
  ]
}

const Switches = () => [
  Toggle('Не давать компьютеру спать', state.server.keepAwake, on => wish(post('/api/server/keep-awake', { on }))),
  Toggle('Запускать вместе с Windows', state.server.autostart, on => wish(post('/api/server/autostart', { on }))),
]

const Stopped = () => [
  Title('Сервер остановлен'),
  Hint('Отряд остаётся на связи через Bluetooth. После запуска телефоны подключатся сами.'),
  Button('Запустить сервер', 'play', () => wish(post('/api/server/start')), { kind: 'main' }),
  Switches(),
  Space(),
  Button('Другой отряд', 'history', () => wish(post('/api/squad/leave')).then(() => change({ start: null }))),
]

/** С6б */
export const StopDialog = () =>
  h('div', { class: 'scrim', key: 'stop', onClick: event => event.target === event.currentTarget && change({ dialog: null }) },
    h('section', { class: 'card dialog' },
      h('h2', null, 'Остановить сервер?'),
      h('p', null, 'Отряд останется на связи через Bluetooth. Когда сервер запустится снова, телефоны подключатся сами.'),
      h('div', { class: 'options' },
        Button('Остановить', null, () => {
          change({ dialog: null })
          wish(post('/api/server/stop'))
        }, { kind: 'danger' }),
        Button('Отмена', null, () => change({ dialog: null })))))
