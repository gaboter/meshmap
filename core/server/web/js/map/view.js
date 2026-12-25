// Карта и всё, что лежит поверх неё. Север всегда сверху, наклона нет, поэтому место на экране считается просто.
import * as maplibre from '../../vendor/maplibre-gl.mjs'
import { headers, writeJournal } from '../lib/api.js'
import { fromPlane, planeX, planeY } from '../lib/geo.js'

const PLACE = 'meshmap-place'
/** Пока никто ничего не выбирал: вся европейская часть России. */
const FIRST_PLACE = { center: [40, 57], zoom: 4 }
const TILE = 512

/** Слой, под который ложатся свои карты: всё выше него это подписи. */
export const BELOW_LABELS = 'water-name'

export class View {
  static async open(container) {
    const style = await (await fetch('/map/style.json')).json()
    const whole = path => new URL(path, location.origin).href.replaceAll('%7B', '{').replaceAll('%7D', '}')
    style.sprite = whole(style.sprite)
    style.glyphs = whole(style.glyphs)
    for (const source of Object.values(style.sources)) source.tiles = source.tiles.map(whole)
    const base = style.layers.map(layer => layer.id)
    style.sources.satellite = { type: 'raster', tiles: [whole('/tiles/satellite/{z}/{x}/{y}')], tileSize: TILE, maxzoom: 12 }
    style.layers.splice(1, 0, { id: 'satellite', type: 'raster', source: 'satellite', layout: { visibility: 'none' } })

    const saved = JSON.parse(localStorage.getItem(PLACE) ?? 'null')
    const map = new maplibre.Map({
      container, style, ...(saved ?? FIRST_PLACE),
      minZoom: 2, maxZoom: 19, maxPitch: 0, dragRotate: false, pitchWithRotate: false, renderWorldCopies: false,
      attributionControl: false, fadeDuration: 100,
      transformRequest: url => (url.startsWith(location.origin) ? { url, headers } : { url }),
    })
    map.touchZoomRotate.disableRotation()
    map.keyboard.disableRotation()
    map.getCanvas().addEventListener('contextmenu', event => event.preventDefault())
    // Плиток не ждём: без интернета они могут не прийти совсем.
    await map.once('style.load')
    return new View(map, base)
  }

  constructor(map, baseLayers) {
    this.map = map
    this.baseLayers = baseLayers
    /** Инструмент, который сейчас держит мышь: рамка области или положение картинки. */
    this.tool = null
    this.known = !!localStorage.getItem(PLACE)
    this.painters = []
    this.missing = new Missing(map)
    map.on('render', () => this.paint())
    map.on('moveend', () => {
      const { lng, lat } = map.getCenter()
      localStorage.setItem(PLACE, JSON.stringify({ center: [lng, lat], zoom: map.getZoom() }))
    })
    // Не скачавшаяся плитка это не ошибка страницы, на её месте видна сетка.
    map.on('error', event => event.tile || writeJournal(event.error?.message ?? 'карта', 'maplibre'))
    this.listenToTool()
  }

  /** Добавляет холст поверх карты. `paint(context)` зовётся после каждого кадра карты и по `repaint`. */
  addCanvas(paint) {
    const canvas = document.createElement('canvas')
    canvas.className = 'over'
    this.map.getCanvasContainer().append(canvas)
    this.painters.push(() => {
      const [width, height] = [Math.round(this.width * devicePixelRatio), Math.round(this.height * devicePixelRatio)]
      if (canvas.width !== width) canvas.width = width
      if (canvas.height !== height) canvas.height = height
      paint()
    })
    return canvas
  }

  get width() { return this.map.getContainer().clientWidth }
  get height() { return this.map.getContainer().clientHeight }

  paint() {
    const center = this.map.getCenter()
    this.scale = TILE * 2 ** this.map.getZoom()
    this.left = planeX(center.lng) * this.scale - this.width / 2
    this.top = planeY(center.lat) * this.scale - this.height / 2
    this.painters.forEach(paint => paint())
  }

  /** Перерисовывает только своё, саму карту не трогает. */
  repaint() {
    if (this.planned) return
    this.planned = requestAnimationFrame(() => {
      this.planned = null
      this.paint()
    })
  }

  /** С плоскости на экран и обратно. */
  toScreen = ({ x, y }) => ({ x: x * this.scale - this.left, y: y * this.scale - this.top })
  fromScreen = ({ x, y }) => ({ x: (x + this.left) / this.scale, y: (y + this.top) / this.scale })
  placeAt = point => fromPlane(this.fromScreen(point))

  /** Часть экрана, которую не закрывают панель, карточка и шкала времени. */
  get free() {
    const edge = (name, side, otherwise) => document.querySelector(name)?.getBoundingClientRect()[side] ?? otherwise
    const [left, right, bottom] = [edge('.side', 'right', 0), edge('.right .card', 'left', this.width), edge('.time', 'top', this.height)]
    return { left, right, bottom, x: (left + right) / 2, y: bottom / 2 }
  }

  /** Ставит место `[долгота, широта]` в середину свободной части экрана. */
  goTo(center, { zoom = Math.max(this.map.getZoom(), 14), animate = true } = {}) {
    const { x, y } = this.free
    const offset = [x - this.width / 2, y - this.height / 2]
    this.map.easeTo({ center, zoom, offset, duration: animate ? 500 : 0 })
  }

  /** Держит место плоскости в середине без движения. */
  follow(place) {
    const { x, y } = this.free
    const center = { x: place.x - (x - this.width / 2) / this.scale, y: place.y - (y - this.height / 2) / this.scale }
    this.map.jumpTo({ center: fromPlane(center) })
  }

  /** Показывает область целиком. */
  fit({ south, west, north, east }, animate = true) {
    const { left, right, bottom } = this.free
    const space = 64
    const padding = { left: left + space, top: space, right: this.width - right + space, bottom: this.height - bottom + space }
    this.map.fitBounds([[west, south], [east, north]], { padding, maxZoom: 16, duration: animate ? 500 : 0 })
  }

  /** Обычная карта, снимки или ничего. */
  setBackground(name) {
    if (this.background === name) return
    this.background = name
    const show = (id, on) => this.map.setLayoutProperty(id, 'visibility', on ? 'visible' : 'none')
    this.baseLayers.forEach(id => show(id, name === 'map'))
    show('satellite', name === 'satellite')
    this.missing.source = { map: 'osm', satellite: 'satellite' }[name] ?? null
  }

  /** Инструмент первым получает мышь. `grab(point)` вернёт функцию, которая ведёт взятое, или ничего. */
  listenToTool() {
    const { map } = this
    map.on('mousedown', event => {
      if (event.originalEvent.button !== 0) return
      const drag = this.tool?.grab(event.point)
      if (!drag) return
      event.preventDefault()
      const move = ({ clientX, clientY }) => {
        const { left, top } = map.getContainer().getBoundingClientRect()
        drag({ x: clientX - left, y: clientY - top })
        this.repaint()
      }
      const stop = () => {
        removeEventListener('mousemove', move)
        removeEventListener('mouseup', stop)
        this.tool?.dropped?.()
      }
      addEventListener('mousemove', move)
      addEventListener('mouseup', stop)
    })
  }

  setTool(tool) {
    this.tool = tool
    this.repaint()
  }
}

/** Помнит, каких плиток нет ни на диске, ни в интернете, и время от времени просит их снова. */
class Missing {
  source = 'osm'
  lost = new Set()
  loaded = new Set()

  constructor(map) {
    this.map = map
    const name = event => `${event.sourceId}/${keyOf(event.tile.tileID.canonical)}`
    map.on('error', event => event.tile && event.sourceId && this.lost.add(name(event)))
    map.on('sourcedata', event => {
      if (!event.tile || event.tile.state !== 'loaded') return
      this.loaded.add(name(event))
      this.lost.delete(name(event))
    })
    setInterval(() => this.lost.size && this.askAgain(), 15000)
  }

  askAgain() {
    for (const id of new Set([...this.lost].map(name => name.split('/')[0]))) {
      const source = this.map.getSource(id)
      source?.setTiles(source.tiles)
    }
    this.lost.clear()
  }

  /** Плитки на экране, вместо которых показать нечего. */
  visible(view) {
    const { source } = this
    if (!source) return null
    const most = source === 'satellite' ? 12 : 14
    const zoom = Math.min(most, Math.max(0, source === 'satellite' ? Math.round(this.map.getZoom()) : Math.floor(this.map.getZoom())))
    const count = 2 ** zoom
    const from = view.fromScreen({ x: 0, y: 0 })
    const to = view.fromScreen({ x: view.width, y: view.height })
    const found = []
    for (let x = Math.max(0, Math.floor(from.x * count)); x <= Math.min(count - 1, Math.floor(to.x * count)); x++) {
      for (let y = Math.max(0, Math.floor(from.y * count)); y <= Math.min(count - 1, Math.floor(to.y * count)); y++) {
        if (this.lost.has(`${source}/${keyOf({ z: zoom, x, y })}`) && !this.hasParent(source, zoom, x, y)) found.push({ zoom, x, y })
      }
    }
    return found
  }

  /** Плитка на несколько масштабов крупнее ещё годится вместо настоящей. */
  hasParent(source, zoom, x, y) {
    for (let up = 1; up <= Math.min(4, zoom); up++) {
      if (this.loaded.has(`${source}/${keyOf({ z: zoom - up, x: x >> up, y: y >> up })}`)) return true
    }
    return false
  }
}

const keyOf = ({ z, x, y }) => `${z}/${x}/${y}`

