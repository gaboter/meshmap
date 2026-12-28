// С7–С7г: доступ через интернет.
import { post, wish } from '../lib/api.js'
import { ago, outOf } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Back, Button, Field, Hint, IconButton, Metrics, Progress, Space, Toggle, Words } from '../ui/controls.js'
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
    Back('Через интернет', () => change({ page: null })),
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
    Hint('Войдите или зарегистрируйтесь, затем откройте лицензии.'),
    Button('Открыть xTunnel', 'link', () => open(CABINET, '_blank', 'noopener')),
    h('h2', { class: 'step' }, '2. Вставьте его сюда'),
    Field('Ключ xTunnel', key, write, {
      onEnter: enable, limit: 512,
      error: wrong && 'Ключ не подошёл. Скопируйте его целиком или проверьте, не занят ли он другим компьютером.',
    }),
    Button('Включить', 'done', enable, { kind: 'main', disabled: !key.trim() }),
    !wrong && Hint('Скачается программа xTunnel, 58 МБ. Данные отряда зашифрованы, сервис их не прочитает.'),
  ]
}

const turn = on => wish(post(`/api/tunnel/${on ? 'enable' : 'disable'}`))
const Switch = (on, note) => Toggle('Через интернет', on, turn, { note })

const KeyRow = () =>
  h('div', { class: 'row' }, Words('Ключ xTunnel', 'Сохранён на этом компьютере'),
    IconButton('trash', 'Забыть ключ', () => wish(post('/api/tunnel/forget-key')), { kind: 'plain' }))

const Off = () => [Switch(false, 'Выключен'), KeyRow()]

function Connecting() {
  const { phase, done, total } = state.tunnel
  const loading = phase === 'downloading'
  return [
    Hint('Подключаем. Это нужно только один раз.'),
    h('div', { class: 'row' },
      Words('Программа xTunnel', loading ? (total ? `Скачано ${outOf(done, total)}` : 'Скачивается') : 'Соединяемся с сервисом'),
      IconButton('close', 'Отменить', () => turn(false), { kind: 'plain large' }),
      loading && Progress(done, total)),
  ]
}

const today = () => ['Данных сегодня', outOf(state.tunnel.today, FREE_BYTES)]

const Working = () => [
  Switch(true, 'Работает'),
  Button('Скопировать ссылку', 'link', copyLink, { kind: 'main' }),
  Metrics([['Подключено', state.tunnel.phones], ['Задержка', `${state.tunnel.delay} мс`], today()]),
  Button('Проверить ещё раз', 'refresh', () => wish(post('/api/tunnel/retry'))),
  KeyRow(),
  Space(),
  Hint('После перезапуска ссылка может смениться. Новую пришлите одному игроку.'),
]

const Broken = () => {
  const { retryAt, lastOk, phones } = state.tunnel
  const left = Math.max(0, Math.ceil((retryAt - Date.now()) / 1000))
  return [
    Switch(true, `Прервался, повторим через ${left} с`),
    Hint('xTunnel не отвечает. Телефоны в этом Wi-Fi остаются на связи, остальные играют по Bluetooth.'),
    Button('Повторить сейчас', 'refresh', () => wish(post('/api/tunnel/retry')), { kind: 'main' }),
    Metrics([['Подключено', phones], ['Связь была', lastOk ? ago(Date.now() - lastOk) : 'Ещё не было'], today()]),
    KeyRow(),
  ]
}
