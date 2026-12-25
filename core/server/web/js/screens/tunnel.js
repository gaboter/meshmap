// С7–С7г: доступ через интернет.
import { post, wish } from '../lib/api.js'
import { age, size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Back, Button, Field, Hint, IconButton, Metrics, Space, Toggle, Words } from '../ui/controls.js'
import { copyLink } from './link.js'

const CABINET = 'https://cabinet2.xtunnel.ru'
const FREE_BYTES = 1024 ** 3

/** Ключ живёт здесь, пока не подошёл. `tried`: какой уже пробовали. */
let [key, tried] = ['', '']

export function Tunnel() {
  const { phase, keySaved } = state.tunnel
  if (phase === 'working') key = tried = ''
  const screens = { downloading: Connecting, connecting: Connecting, working: Working, broken: Broken, badKey: Form }
  return [
    Back('Доступ по ссылке', () => change({ page: null })),
    (screens[phase] ?? (keySaved ? Off : Form))(),
  ]
}

async function enable() {
  if (!key.trim()) return
  tried = key
  await wish(post('/api/tunnel/enable', { key: key.trim() }))
}

function Form() {
  const wrong = state.tunnel.phase === 'badKey' && key === tried
  const write = value => {
    key = value
    change({})
  }
  return [
    Hint('Телефоны подключатся через мобильный интернет, даже если компьютер стоит дома. Адрес выдаёт сервис xTunnel, бесплатно до 1 ГБ в день.'),
    h('h2', { class: 'step' }, '1. Скопируйте ключ'),
    Hint('Войдите в кабинет xTunnel и откройте раздел лицензий.'),
    Button('Открыть xTunnel', 'link', () => open(CABINET, '_blank', 'noopener')),
    h('h2', { class: 'step' }, '2. Вставьте его сюда'),
    Field('Ключ xTunnel', key, write, {
      onEnter: enable, limit: 512,
      error: wrong && 'Ключ не подошёл. Скопируйте его целиком или проверьте, не занят ли он другим компьютером.',
    }),
    Button('Включить', 'done', enable, { kind: 'main', disabled: !key.trim() }),
    Hint('Скачается программа xTunnel, 58 МБ. Данные отряда зашифрованы, сервис их не прочитает.'),
  ]
}

const turn = on => wish(post(`/api/tunnel/${on ? 'enable' : 'disable'}`))
const Switch = (on, note) => Toggle('Доступ по ссылке', on, turn, { note })

const KeyRow = () =>
  h('div', { class: 'row' }, Words('Ключ xTunnel', 'Сохранён на этом компьютере'),
    IconButton('trash', 'Забыть ключ', () => wish(post('/api/tunnel/forget-key')), { kind: 'plain' }))

const Off = () => [Switch(false, 'Выключен'), KeyRow()]

function Connecting() {
  const { phase, done, total } = state.tunnel
  const loading = phase === 'downloading'
  return [
    Hint('Подключаем. Обычно нужно сделать это один раз.'),
    h('div', { class: 'row' },
      Words('Программа xTunnel', loading ? (total ? `Скачано ${size(done)} из ${size(total)}` : 'Скачивается') : 'Соединяемся с сервисом'),
      IconButton('close', 'Отменить', () => turn(false), { kind: 'plain large' })),
    loading && h('div', { class: 'progress' }, h('i', { style: `width:${total ? (done / total) * 100 : 0}%` })),
  ]
}

const today = () => ['Данных сегодня', `${size(state.tunnel.today)} из ${size(FREE_BYTES)}`]

const Working = () => [
  Switch(true, 'Работает'),
  Button('Скопировать ссылку', 'link', copyLink, { kind: 'main' }),
  Metrics([['Подключено по ссылке', state.tunnel.phones], ['Ответ через интернет', `${state.tunnel.delay} мс`], today()]),
  Button('Проверить ещё раз', 'refresh', () => wish(post('/api/tunnel/retry'))),
  KeyRow(),
  Space(),
  Hint('После перезапуска сервера ссылка может смениться. Тогда пришлите отряду новую.'),
]

const Broken = () => {
  const { retryAt, lastOk, phones } = state.tunnel
  const left = Math.max(0, Math.ceil((retryAt - Date.now()) / 1000))
  return [
    Switch(true, `Прервался, повторим через ${left} с`),
    Hint('xTunnel не отвечает. Телефоны в этом Wi-Fi остаются на связи, остальные через Bluetooth.'),
    Button('Повторить сейчас', 'refresh', () => wish(post('/api/tunnel/retry')), { kind: 'main' }),
    Metrics([['Подключено по ссылке', phones], ['Был на связи', lastOk ? `${age(Date.now() - lastOk)} назад` : 'Ещё не был'], today()]),
    KeyRow(),
  ]
}
