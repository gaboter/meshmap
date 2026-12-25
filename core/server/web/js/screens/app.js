// Вся страница: меню, панель и то, что лежит над картой.
import { change, openTab, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { stage } from '../map/stage.js'
import { Icon, IconButton, ServerIcon, WavesIcon } from '../ui/controls.js'
import { playback } from '../history/playback.js'
import { History, isEmpty, TimePanel, WalkerCard } from './history.js'
import { Layers } from './layers.js'
import { FullCode } from './link.js'
import { Maps } from './maps.js'
import { findMarker, MarkerCard, Wheel } from './markers.js'
import { Offline } from './offline.js'
import { PlayerCard, Players } from './players.js'
import { Server, StopDialog } from './server.js'
import { Start } from './start.js'
import { isRestarting, UpdateButton, UpdateDialog } from './update.js'

const TABS = [['players', 'Игроки', 'people', Players], ['history', 'История', 'history', History], ['maps', 'Карты', 'map', Maps],
  ['offline', 'Офлайн', 'download', Offline], ['server', 'Сервер', 'server', Server]]

/** Дольше этого программа после обновления не запускается. */
const RESTART_MS = 60_000

export function App() {
  if (state.link === 'lost' && isRestarting() && Date.now() - state.lostAt < RESTART_MS) return UpdateDialog()
  if (state.link !== 'on' || !state.server) return state.link === 'waiting' ? null : NoProgram()
  const update = (state.dialog === 'update' || isRestarting()) && UpdateDialog()
  if (!state.game) return [Start(), Notice(), update]
  const Screen = TABS.find(([tab]) => tab === state.tab)[3]
  return [
    Menu(),
    h('aside', { class: 'side', key: `side-${state.tab}` }, Screen(), UpdateButton()),
    state.tab !== 'history' && !state.game.solo && Plate(),
    Right(), Zoom(),
    h('div', { class: 'credit', key: 'credit' }, { map: '© OpenStreetMap', satellite: '© VersaTiles sources' }[state.background]),
    state.tab === 'history' && playback.day && TimePanel(),
    state.wheel && Wheel(state.wheel),
    Notice(),
    state.dropping && Drop(),
    state.dialog === 'stop' && StopDialog(),
    update,
    state.fullCode && FullCode(),
  ]
}

/** Место под шкалу времени нужно кнопкам карты и сообщениям. */
export const pageClass = () => (state.tab === 'history' && state.game && playback.day ? `with-time ${isEmpty() ? 'empty' : ''}` : '')

const Menu = () =>
  h('nav', { class: 'menu', key: 'menu' }, h('img', { class: 'logo', src: '/logo/mark.svg', alt: 'meshmap' }),
    TABS.map(([tab, title, icon]) => [
      tab === 'server' && h('span', { class: 'space' }),
      tab === 'history' && state.game.solo ? null
        : h('button', { key: tab, class: state.tab === tab ? 'on' : '', 'aria-current': state.tab === tab ? 'page' : null, onClick: () => openTab(tab) }, Icon(icon), title),
    ]))

/** Кто на связи: телефоны, подключённые к серверу, и игроки, которых видно через них. */
function Plate() {
  const { running, phones, through, sent, received } = state.server
  return h('div', { class: 'plate', key: 'plate', title: `Телефонов подключено: ${phones}. Через них по Bluetooth: ${through}.` },
    h('span', { class: running ? (phones ? 'good' : 'off') : 'bad' }, ServerIcon({ sent, received, lost: !running })), phones,
    h('span', { class: through ? 'good' : 'off' }, WavesIcon()), through)
}

const Right = () =>
  h('div', { class: 'right', key: 'right' },
    IconButton('layers', 'Слои', () => change({ layers: !state.layers, selected: null }), { kind: 'middle', big: true }), Card())

function Card() {
  if (state.layers) return Layers()
  const { player, marker } = state.selected ?? {}
  if (state.tab === 'history') {
    const walker = playback.day?.walkers.get(player)
    return walker && WalkerCard(walker)
  }
  const found = player != null && state.game.players.find(({ id }) => id === player)
  if (found) return PlayerCard(found)
  const mark = marker && findMarker(marker)
  return mark && MarkerCard(mark)
}

const Zoom = () =>
  h('div', { class: 'zoom', key: 'zoom' },
    IconButton('plus', 'Ближе', () => stage.view.map.zoomIn(), { kind: 'round' }),
    IconButton('minus', 'Дальше', () => stage.view.map.zoomOut(), { kind: 'round' }))

const Notice = () => state.notice && h('div', { class: 'notice', key: 'notice', role: 'status' }, state.notice)

const Drop = () =>
  h('div', { class: 'drop', key: 'drop' }, 'Отпустите, чтобы добавить карту', h('p', null, 'KMZ, KML, MBTiles, PMTiles, PNG или JPG'))

const NoProgram = () =>
  h('div', { class: 'scrim', key: 'lost' },
    h('section', { class: 'card dialog' },
      h('h2', null, state.link === 'stranger' ? 'Откройте карту заново' : 'Программа закрыта'),
      h('p', null, state.link === 'stranger' ? 'Нажмите на значок meshmap у часов и выберите «Открыть карту».' : 'Запустите meshmap, карта откроется в новой вкладке.')))
