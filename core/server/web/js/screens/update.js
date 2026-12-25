// Обновление программы: строка в справке и кнопки к ней.
import { ask, post, wish } from '../lib/api.js'
import { size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Button, Words } from '../ui/controls.js'

const RELEASES = 'https://github.com/gaboter/meshmap/releases/latest'

export const isRestarting = () => state.update.phase === 'restarting'

/** Начатое обновление просто показываем, иначе проверяем заново. */
export const startCheck = () => state.update.phase === 'downloading' || isRestarting() || check()

async function check() {
  change({ update: { phase: 'checking' } })
  const asked = ask('/api/update/check', { method: 'POST' }).then(answer => answer.json())
  const update = (await wish(asked)) ? await asked : { phase: 'unchecked' }
  change({ update })
}

const install = () => wish(post('/api/update/install'))
const cancel = () => wish(post('/api/update/cancel'))

export const UpdateStatus = () => h('div', { class: 'update', 'aria-live': 'polite' }, (STATUS[state.update.phase] ?? Checking)(state.update))

const Line = (text, note) => h('div', { class: 'row' }, Words(text, note))

const Checking = () => Line('Проверяем обновление')

const Latest = () => Line('Установлена последняя версия')

const Unchecked = () => [Line('Не удалось проверить обновление', 'Нужен интернет.'), Button('Повторить', null, check)]

const Found = ({ version, size: bytes, canCheck }) =>
  canCheck
    ? [Line(`Вышла версия ${version}`, `${size(bytes)}. ${restart()}`), Button('Установить обновление', null, install, { kind: 'main' })]
    : [Line(`Вышла версия ${version}`, 'Проверить этот файл программа не может. Скачайте его сами.'),
      Button('Открыть страницу', null, () => window.open(RELEASES, '_blank', 'noopener'), { kind: 'main' })]

const restart = () => (state.server.running ? 'Сервер перезапустится, телефоны подключатся сами.' : 'Программа перезапустится.')

const Downloading = ({ version, done, total }) => [
  Line(`Скачиваем версию ${version}`, `${size(done)} из ${size(total)}`),
  h('div', { class: 'progress' }, h('i', { style: `width:${(done / total) * 100}%` })),
  Button('Отмена', null, cancel),
]

const Restarting = () => Line('Перезапускаем', 'Страница обновится сама.')

const Failed = ({ why }) => [Line('Не удалось обновить', why), Button('Повторить', null, install, { kind: 'main' })]

const STATUS = { latest: Latest, unchecked: Unchecked, found: Found, downloading: Downloading, restarting: Restarting, failed: Failed }
