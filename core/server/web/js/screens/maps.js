// С3–С3г: свои карты.
import { get, wish } from '../lib/api.js'
import { date, length, size } from '../lib/format.js'
import { change, state, tell } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { stage } from '../map/stage.js'
import { goToMap, lookAt, pickFile, removeMap, sendMap, stopSending, thumbnail } from '../maps/actions.js'
import { Placing } from '../maps/placing.js'
import { Back, Button, Hint, Icon, IconButton, Metrics, Search, Space, Title } from '../ui/controls.js'

export function Maps() {
  const map = state.maps.find(({ id }) => id === state.map)
  if (map && state.page === 'place') return Place(map)
  if (map) return MapPage(map)
  return [
    Title('Мои карты'),
    h('div', { class: 'scroll' }, state.maps.map(MapRow)),
    state.adding && Hint(`Добавляем «${state.adding}»`),
    Hint(state.maps.length ? 'Или перетащите файл в окно' : 'Подойдёт KMZ, KML, MBTiles, PMTiles, PNG или JPG. Файл можно перетащить в окно.'),
    Button('Добавить карту', 'plus', pickFile, { kind: 'main', disabled: !!state.adding }),
  ]
}

const MapRow = map =>
  h('div', { key: map.id, class: `map-row ${map.shown ? '' : 'hidden'}` },
    h('button', { class: 'open', onClick: () => change({ page: 'map', map: map.id }) },
      h('span', { class: 'thumb', ref: el => showThumbnail(el, map.id) }, Icon('map')),
      h('span', { class: 'words' }, h('b', null, map.name), h('span', { class: 'note' }, map.sent ? `${date(map.addedAt)}, у отряда` : date(map.addedAt)))),
    IconButton(map.shown ? 'eye' : 'eye-off', `${map.shown ? 'Скрыть' : 'Показать'} ${map.name}`, () => lookAt(map.id, { shown: !map.shown }), { kind: `large ${map.shown ? 'main' : 'sunk'}` }))

async function showThumbnail(el, id) {
  if (el.shownId === id) return
  el.shownId = id
  const url = await thumbnail(id)
  if (!url) return
  el.style.backgroundImage = `url(${url})`
  el.firstChild.style.display = 'none'
}

function MapPage(map) {
  const show = () => {
    if (!map.shown) lookAt(map.id, { shown: true })
    goToMap(map)
  }
  return [
    Back(map.name, () => change({ page: null, map: null })),
    Metrics([['Добавлена', date(map.addedAt)], ['Размер файла', size(map.bytes)], ['Точек', map.points]]),
    Button('Показать на карте', 'map', show, { kind: 'main', disabled: !map.bounds }),
    map.canMove && Button('Изменить положение', 'move', () => {
      goToMap(map)
      change({ page: 'place' })
    }),
    !state.game.solo && Sending(map),
    Space(),
    Button('Удалить', 'trash', () => removeMap(map.id), { kind: 'danger' }),
  ]
}

function Sending(map) {
  if (!map.canSend) return Hint('Такой файл телефон открыть не может, поэтому отряду его не отправить.')
  if (!map.sent) return [Button('Отправить отряду', 'share', () => sendMap(map.id)), Hint('Телефоны скачают карту с сервера, когда будут на связи.')]
  return [
    map.sentOutdated && Button('Отправить новое положение', 'share', () => sendMap(map.id)),
    Button('Больше не отправлять', 'close', () => stopSending(map.id)),
    Hint(map.sentOutdated ? 'У отряда карта лежит на прежнем месте.' : 'Телефоны скачивают карту с сервера, когда они на связи.'),
  ]
}

const LOOK = { timer: 0 }

/** Экран положения. Пока инструмент не взял карту, показывать нечего. */
function Place(map) {
  const { tool } = stage.view ?? {}
  if (!(tool instanceof Placing) || tool.map.id !== map.id) return [Back('Положение', () => change({ page: 'map' }))]
  const opacity = tool.opacity ?? map.opacity
  const { width, height } = tool.size
  const setOpacity = value => {
    tool.opacity = value
    clearTimeout(LOOK.timer)
    LOOK.timer = setTimeout(() => lookAt(map.id, { opacity: value }), 200)
    change({})
  }
  const undo = () => {
    tool.move = { ...tool.first.move }
    tool.opacity = tool.first.opacity
    lookAt(map.id, { shift: tool.move, opacity: tool.opacity })
    change({})
  }
  return [
    Back('Положение', () => change({ page: 'map' })),
    PlaceSearch(),
    Opacity(opacity, setOpacity),
    Metrics([['Поворот', `${tool.turn}°`], ['Ширина', length(width)], ['Высота', length(height)]]),
    Hint('Тяните картинку мышью, углы меняют размер, круглая ручка поворачивает.'),
    Space(),
    Button('Вернуть как было', 'undo', undo),
    Button('Готово', 'done', () => change({ page: null, map: null }), { kind: 'main' }),
  ]
}

/** Прозрачность: сто процентов значит, что карты не видно. */
function Opacity(opacity, onChange) {
  const share = 1 - opacity
  const grab = event => {
    const rail = event.currentTarget
    const { left, width } = rail.getBoundingClientRect()
    const set = ({ clientX }) => onChange(1 - Math.round(Math.min(1, Math.max(0, (clientX - left - 25) / (width - 50))) * 100) / 100)
    rail.setPointerCapture(event.pointerId)
    set(event)
    rail.onpointermove = set
    rail.onpointerup = () => (rail.onpointermove = null)
  }
  return h('div', { class: 'slider' }, 'Прозрачность',
    h('div', { class: 'rail', style: `--share:${share};--at:${share * 100}%`, onPointerdown: grab }, h('span', { class: 'thumb-value' }, `${Math.round(share * 100)}%`)))
}

let searching = 0
/** Поиск места по названию или координатам. Ищет по Enter: источник просит не чаще раза в секунду. */
export function PlaceSearch() {
  const find = async event => {
    if (event.key !== 'Enter' || !state.search.trim()) return
    const mine = ++searching
    change({ found: null })
    let found
    await wish(get(`/api/search?q=${encodeURIComponent(state.search)}`).then(list => (found = list)))
    if (mine !== searching || !found) return
    if (!found.length) tell('Ничего не нашлось.')
    if (found.length === 1) goToFound(found[0])
    else change({ found })
  }
  return h('div', { class: 'found', onKeydown: find },
    Search('Город, место или координаты', state.search, search => change({ search, found: null })),
    state.found?.map((place, number) =>
      h('button', { key: number, class: 'row low press', onClick: () => goToFound(place) }, h('span', { class: 'words' }, h('div', null, place.title), place.note && h('div', { class: 'note' }, place.note)))))
}

function goToFound(place) {
  change({ found: null })
  if (place.bounds) stage.view.fit(place.bounds)
  else stage.view.goTo([place.lon, place.lat])
}

/** Положение сохраняется, как только мышь отпустили. */
stage.onPlace = (id, look) => lookAt(id, look)
