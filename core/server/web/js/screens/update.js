// Обновление программы: кнопка и окно, в котором оно идёт.
import { ask, post, wish } from '../lib/api.js'
import { size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Button, IconButton } from '../ui/controls.js'

const RELEASES = 'https://github.com/gaboter/meshmap/releases/latest'

export const UpdateButton = () =>
  h('div', { class: 'update', key: 'update-button' }, IconButton('refresh', 'Проверить обновление', open, { kind: 'plain' }))

/** Начатое обновление просто показываем, иначе проверяем заново. */
function open() {
  change({ dialog: 'update' })
  if (!['downloading', 'restarting'].includes(state.update.phase)) check()
}

async function check() {
  change({ update: { phase: 'checking' } })
  const asked = ask('/api/update/check', { method: 'POST' }).then(answer => answer.json())
  const update = (await wish(asked)) ? await asked : { phase: 'unchecked' }
  change({ update })
}

const install = () => wish(post('/api/update/install'))
const cancel = () => wish(post('/api/update/cancel'))
const close = () => change({ dialog: null })

export const isRestarting = () => state.update.phase === 'restarting'

export const UpdateDialog = () =>
  h('div', { class: 'scrim', key: 'update', onClick: event => event.target === event.currentTarget && close() },
    h('section', { class: 'card dialog', role: 'dialog', 'aria-live': 'polite' }, (SCREENS[state.update.phase] ?? Checking)(state.update)))

const Buttons = (...buttons) => h('div', { class: 'options' }, buttons)
const Close = () => Button('Закрыть', null, close)

const Checking = () => [h('h2', null, 'Проверяем обновление'), Buttons(Close())]

const Latest = () => [
  h('h2', null, 'Установлена последняя версия'),
  h('p', null, `meshmap ${state.program.version}`),
  Buttons(Close()),
]

const Unchecked = () => [
  h('h2', null, 'Не удалось проверить'),
  h('p', null, 'Нужен интернет.'),
  Buttons(Button('Повторить', null, check, { kind: 'main' }), Close()),
]

const Found = ({ version, size: bytes, canCheck }) => [
  h('h2', null, `Вышла версия ${version}`),
  h('p', null, canCheck ? `${size(bytes)}. ${restart()}` : 'Проверить этот файл программа не может. Скачайте его сами.'),
  Buttons(
    canCheck
      ? Button('Обновить', null, install, { kind: 'main' })
      : Button('Открыть страницу', null, () => window.open(RELEASES, '_blank', 'noopener'), { kind: 'main' }),
    Button('Не сейчас', null, close)),
]

const restart = () => (state.server.running ? 'Сервер перезапустится, телефоны подключатся сами.' : 'Программа перезапустится.')

const Downloading = ({ version, done, total }) => [
  h('h2', null, `Скачиваем версию ${version}`),
  h('p', null, `${size(done)} из ${size(total)}`),
  h('div', { class: 'progress' }, h('i', { style: `width:${(done / total) * 100}%` })),
  Buttons(Button('Отмена', null, cancel)),
]

const Restarting = () => [h('h2', null, 'Перезапускаем'), h('p', null, 'Страница обновится сама.')]

const Failed = ({ why }) => [
  h('h2', null, 'Не удалось обновить'),
  h('p', null, why),
  Buttons(Button('Повторить', null, install, { kind: 'main' }), Close()),
]

const SCREENS = { latest: Latest, unchecked: Unchecked, found: Found, downloading: Downloading, restarting: Restarting, failed: Failed }
