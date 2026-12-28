// Бойцы, метки и подписи поверх карты. Рисуются на обычном холсте: так сотня знаков не нагружает карту.
import { picture } from '../lib/api.js'
import { OUTLINE, PANEL, TEXT } from '../lib/colors.js'
import { paintAlly } from '../ui/ally.js'
import { ALIVE, loadSigns, paintVitals, severity, wordsColor } from '../ui/vitals.js'
import { paintGrid } from './grid.js'
import { placeLabels } from './labels.js'

const MARKERS = ['marker_infantry', 'marker_vehicle', 'marker_mortar', 'marker_sniper',
  'marker_danger', 'marker_rally', 'marker_medic', 'marker_ammo']
const DROP = 44
const VITALS = 24
/** Знак в углу группы и его место от середины. */
const BADGE = 25
const CORNER = 17.5
const MARKER = 44
/** Знаки ближе этого сливаются в один с числом. */
const MERGE = 24
const TOUCH = 22
const PALE = 0.3

/** Боец: `{ id, x, y, heading, vitals, color, old, name, pale }`, где x и y это место на плоскости. Метка: `{ id, x, y, kind, picture }`. */
export class Scene {
  units = []
  markers = []
  /** Кого обвести: `{ player }` или `{ marker }`. */
  selected = null
  images = new Map()
  /** Готовые капли и знаки состояний. Их немного: сколько цветов, столько и знаков. */
  baked = new Map()

  static async open(view) {
    const scene = new Scene(view)
    await scene.prepare()
    return scene
  }

  constructor(view) {
    this.view = view
    this.canvas = view.addCanvas(() => this.paint())
    this.context = this.canvas.getContext('2d')
    this.widths = new Map()
  }

  /** Знаки заранее превращаем в точки экрана: рисовать SVG на каждом кадре дорого. */
  async prepare() {
    this.ratio = devicePixelRatio
    this.baked.clear()
    await Promise.all([loadSigns(), ...MARKERS.map(async name => {
      const image = new Image()
      image.src = `/signs/${name}.svg`
      await image.decode()
      this.images.set(name, this.bakeImage(image, MARKER))
    })])
    this.view.repaint()
  }

  /** `draw` рисует вокруг начала координат, знак занимает `side` на `side`. */
  bake(side, draw) {
    const canvas = document.createElement('canvas')
    canvas.width = canvas.height = Math.ceil(side * devicePixelRatio)
    const context = canvas.getContext('2d')
    context.scale(canvas.width / side, canvas.height / side)
    context.translate(side / 2, side / 2)
    draw(context)
    return canvas
  }

  bakeImage = (image, side) => this.bake(side, context => context.drawImage(image, -side / 2, -side / 2, side, side))

  once(key, side, draw) {
    if (!this.baked.has(key)) this.baked.set(key, this.bake(side, draw))
    return this.baked.get(key)
  }

  ally({ color, old, heading }) {
    const directed = heading != null
    return this.once(`${color} ${old} ${directed}`, DROP, context => paintAlly(context, { color, old, directed }))
  }

  vitals(vitals, side) {
    return this.once(JSON.stringify([vitals.sign, vitals.paint, side]), side, context => paintVitals(context, vitals, side))
  }

  /** Рисунок своей метки приходит от автора позже самой метки. */
  ownPicture(name) {
    if (!name) return null
    if (!this.images.has(name)) {
      this.images.set(name, null)
      picture(`/api/picture/${name}`).then(async url => {
        if (!url) return
        const image = new Image()
        image.src = url
        await image.decode()
        this.images.set(name, this.bakeImage(image, MARKER))
        this.view.repaint()
      })
    }
    return this.images.get(name)
  }

  paint() {
    const { context, view } = this
    if (this.ratio !== devicePixelRatio) this.prepare()
    context.setTransform(devicePixelRatio, 0, 0, devicePixelRatio, 0, 0)
    context.clearRect(0, 0, view.width, view.height)
    paintGrid(context, view)

    const seen = item => ({ item, ...view.toScreen(item) })
    const near = ({ x, y }) => x > -60 && y > -60 && x < view.width + 60 && y < view.height + 60
    this.shownMarkers = this.markers.map(seen).filter(near)
    this.shownUnits = this.merge(this.units.map(seen).filter(near))

    this.shownMarkers.forEach(marker => this.paintMarker(marker))
    // Выбранный лежит сверху, раненые и мёртвые выше живых.
    const order = [...this.shownUnits].sort((a, b) => a.rank - b.rank)
    order.forEach(unit => this.paintUnit(unit))
    this.paintLabels(order.reverse())
    view.tool?.paint(context)
  }

  isSelected = unit => this.selected?.player === unit.id

  /** Знаки, которые закрыли бы друг друга, собирает в группы. Выбранный всегда сам по себе. */
  merge(units) {
    const groups = []
    for (const unit of units) {
      const alone = this.isSelected(unit.item) || unit.item.pale
      const group = !alone && groups.find(other => !other.alone && Math.hypot(other.x - unit.x, other.y - unit.y) < MERGE)
      if (group) group.members.push(unit)
      else groups.push({ x: unit.x, y: unit.y, alone, members: [unit] })
    }
    return groups.map(({ members }) => {
      const middle = axis => members.reduce((sum, unit) => sum + unit[axis], 0) / members.length
      const worst = members.map(unit => unit.item.vitals).reduce((a, b) => (severity(b) > severity(a) ? b : a))
      const rank = this.isSelected(members[0].item) ? 9 : members[0].item.pale ? -1 : severity(worst)
      return { x: middle('x'), y: middle('y'), members: members.map(unit => unit.item), worst, rank }
    })
  }

  paintUnit({ x, y, members, worst }) {
    const { context } = this
    const [unit] = members
    context.save()
    context.translate(x, y)
    if (unit.pale) context.globalAlpha = PALE
    if (this.isSelected(unit)) this.paintRing(31)
    if (members.length > 1) {
      circle(context, 22.5, PANEL, TEXT, 3)
      write(context, String(members.length), '600 20px "Fira Sans Condensed"', TEXT)
      if (worst.id !== ALIVE) {
        context.translate(CORNER, -CORNER)
        // Отделяет знак от круга под ним.
        circle(context, BADGE / 2 - 1, OUTLINE, OUTLINE, 2)
        this.stamp(this.vitals(worst, BADGE - 4), BADGE - 4)
      }
    } else {
      const turn = ((unit.heading ?? 0) * Math.PI) / 180
      context.rotate(turn)
      this.stamp(this.ally(unit), DROP)
      // Знак состояния всегда стоит ровно.
      context.rotate(-turn)
      if (unit.vitals.id !== ALIVE) this.stamp(this.vitals(unit.vitals, VITALS), VITALS)
    }
    context.restore()
  }

  paintMarker({ item, x, y }) {
    const { context } = this
    context.save()
    context.translate(x, y)
    if (this.selected?.marker === item.id) this.paintRing(34)
    const image = item.kind ? this.images.get(`marker_${item.kind}`) : this.ownPicture(item.picture)
    if (image) this.stamp(image, MARKER)
    else circle(context, 12, OUTLINE, TEXT, 2)
    context.restore()
  }

  paintRing(radius) {
    this.context.beginPath()
    this.context.arc(0, 0, radius, 0, Math.PI * 2)
    this.context.strokeStyle = TEXT
    this.context.lineWidth = 2
    this.context.stroke()
  }

  stamp(image, side) {
    if (image) this.context.drawImage(image, -side / 2, -side / 2, side, side)
  }

  paintLabels(units) {
    const { context } = this
    const font = '500 14px "Fira Sans Condensed"'
    const label = ({ members }) => (members.length > 1 ? null : { width: this.widthOf(members[0].name, font) + 12, height: 20 })
    const taken = this.shownMarkers.map(({ x, y }) => ({ x, y }))
    const signs = units.map(unit => {
      const [{ heading }] = unit.members
      return { x: unit.x, y: unit.y, heading, selected: this.isSelected(unit.members[0]), label: label(unit) }
    })
    placeLabels(signs, taken).forEach((place, index) => {
      if (!place) return
      const [unit] = units[index].members
      context.save()
      if (unit.pale) context.globalAlpha = PALE
      context.translate(place.x + place.width / 2, place.y + place.height / 2)
      context.fillStyle = '#141616f0'
      context.beginPath()
      context.roundRect(-place.width / 2, -10, place.width, 20, 6)
      context.fill()
      write(context, unit.name, font, wordsColor(unit.vitals))
      context.restore()
    })
  }

  widthOf(text, font) {
    if (!this.widths.has(text)) {
      this.context.font = font
      this.widths.set(text, this.context.measureText(text).width)
    }
    return this.widths.get(text)
  }

  /** Что лежит под мышью: `{ members }`, `{ marker }` или ничего. */
  hit(point) {
    const closest = items => items
      .map(item => ({ item, far: Math.hypot(item.x - point.x, item.y - point.y) }))
      .filter(({ far }) => far < TOUCH)
      .sort((a, b) => a.far - b.far)[0]?.item
    const unit = closest(this.shownUnits ?? [])
    if (unit) return { members: unit.members }
    const marker = closest(this.shownMarkers ?? [])
    return marker && { marker: marker.item.id }
  }
}

function circle(context, radius, fill, stroke, width) {
  context.beginPath()
  context.arc(0, 0, radius, 0, Math.PI * 2)
  context.fillStyle = fill
  context.fill()
  context.strokeStyle = stroke
  context.lineWidth = width
  context.stroke()
}

function write(context, text, font, color) {
  context.font = font
  context.fillStyle = color
  context.textAlign = 'center'
  context.textBaseline = 'middle'
  context.fillText(text, 0, 1)
}
