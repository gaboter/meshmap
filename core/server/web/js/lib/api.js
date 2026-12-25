// Разговор с программой. Без ключа сеанса она не отвечает никому.
import { change, state, tell } from './state.js'

const KEY = 'meshmap-key'

/** Ключ приходит в адресе после решётки. Оттуда его сразу убираем, чтобы он не остался на виду и в закладках. */
const key = (() => {
  const given = location.hash.slice(1)
  if (given) {
    localStorage.setItem(KEY, given)
    history.replaceState(null, '', location.pathname)
  }
  return given || localStorage.getItem(KEY) || ''
})()

addEventListener('hashchange', () => location.reload())

export const headers = { 'X-Meshmap-Key': key }

export class Refused extends Error {}

export async function ask(path, options = {}) {
  const answer = await fetch(path, { ...options, headers: { ...headers, ...options.headers } })
  if (answer.ok) return answer
  const { error } = await answer.json().catch(() => ({}))
  throw new Refused(error ?? 'Не получилось. Попробуйте ещё раз.')
}

export const get = async path => (await ask(path)).json()

export const post = (path, body = {}) =>
  ask(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

/** Просьба человека. Если она не удалась, он увидит почему. Возвращает, получилось ли. */
export async function wish(work) {
  try {
    await work
    return true
  } catch (error) {
    tell(error instanceof Refused ? error.message : 'Программа не отвечает.')
    return false
  }
}

/** Картинку нельзя просто поставить в `src`: браузер не добавит к запросу ключ. */
const pictures = new Map()
export function picture(path) {
  if (!pictures.has(path)) pictures.set(path, ask(path).then(answer => answer.blob()).then(URL.createObjectURL).catch(() => null))
  return pictures.get(path)
}

/** Принимает состояние программы и сам восстанавливает связь. */
export function listen() {
  const address = `ws://${location.host}/api/live`
  const socket = new WebSocket(address, ['meshmap', `key.${key}`])
  socket.onopen = () => change({ link: 'on', lostAt: null })
  socket.onmessage = ({ data }) => {
    const news = JSON.parse(data)
    // Программа обновилась, а эта страница осталась от прежней версии.
    if (news.program && state.program && news.program.version !== state.program.version) location.reload()
    else change(news)
  }
  socket.onclose = async () => {
    const answer = await fetch('/api/live', { headers }).catch(() => null)
    change({ link: answer?.status === 401 ? 'stranger' : 'lost', lostAt: state.lostAt ?? Date.now() })
    setTimeout(listen, 1000)
  }
}

/** Ошибки страницы попадают в общий журнал. */
let written = 0
export function writeJournal(text, place = '') {
  if (written++ < 20) post('/api/journal', { text: String(text), place: String(place) }).catch(() => {})
}
