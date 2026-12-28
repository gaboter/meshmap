// Обновление программы: строка в справке и кнопки к ней.
import { ask, post, wish } from '../lib/api.js'
import { outOf, size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { Button, Icon, IconButton, Progress, Words } from '../ui/controls.js'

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

const Line = (icon, text, note, ...more) => h('div', { class: 'row' }, Icon(icon), Words(text, note), more)

const Checking = () => Line('refresh', 'Проверяем обновление')

const Latest = () => Line('done', 'Установлена последняя версия')

const Unchecked = () => [Line('no-internet', 'Не удалось проверить', 'Нужен интернет'), Button('Повторить', 'refresh', check)]

const Found = ({ version, size: bytes, canCheck }) =>
  canCheck
    ? [Line('download', `Вышла версия ${version}`, `${size(bytes)}. ${restart()}`), Button('Установить обновление', 'download', install, { kind: 'main' })]
    : [Line('download', `Вышла версия ${version}`, 'Скачайте её на странице выпуска'),
      Button('Открыть страницу', null, () => window.open(RELEASES, '_blank', 'noopener'), { kind: 'main' })]

const restart = () => (state.server.running ? 'Сервер перезапустится, ссылка может смениться.' : 'Программа перезапустится.')

const Downloading = ({ version, done, total }) =>
  Line('download', `Скачиваем версию ${version}`, outOf(done, total), IconButton('close', 'Отменить', cancel), Progress(done, total))

const Restarting = () => Line('refresh', 'Перезапускаем', 'Страница обновится сама')

const Failed = ({ why }) => [Line('no-internet', 'Не удалось обновить', why), Button('Повторить', null, install, { kind: 'main' })]

const STATUS = { latest: Latest, unchecked: Unchecked, found: Found, downloading: Downloading, restarting: Restarting, failed: Failed }
