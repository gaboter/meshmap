// Свою карту тянут мышью: за середину, за углы и за круглую ручку поворота.
import { metersAt, latOf, toPlane } from '../lib/geo.js'
import { change } from '../lib/state.js'
import { inside, near, paintFrame, paintHandle } from '../map/handles.js'
import { centerOf, cornersOf, movePoint } from './move.js'

const STEM = 84
const DEGREES = 180 / Math.PI
const between = (a, b) => ({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 })
const distance = (a, b) => Math.hypot(a.x - b.x, a.y - b.y)
const angle = (from, to) => Math.atan2(to.y - from.y, to.x - from.x) * DEGREES

export class Placing {
  /** `onDrop(move)` зовётся, когда мышь отпустили. */
  constructor(view, map, content, onDrop) {
    this.view = view
    this.map = map
    this.move = { ...map.shift }
    this.first = { move: { ...map.shift }, opacity: map.opacity }
    this.center = centerOf(map.bounds)
    // У повёрнутой картинки рамка идёт по её краям, у остального по прямоугольнику вокруг.
    const alone = content.images.length === 1 && !content.pins.length && !content.strokes.length && !content.areas.length
    this.base = (alone ? content.images[0].corners : cornersOf(map.bounds)).map(toPlane)
    this.turnImage = new Path2D('M20 12C20.002 13.842 19.369 15.628 18.207 17.057C17.045 18.486 15.425 19.47 13.621 19.844C11.818 20.217 9.94 19.956 8.307 19.106C6.673 18.256 5.382 16.868 4.653 15.176C3.924 13.485 3.801 11.594 4.305 9.822C4.809 8.05 5.908 6.507 7.418 5.452C8.928 4.397 10.755 3.895 12.592 4.031C14.429 4.168 16.163 4.934 17.5 6.2L20 8.5M15.5 8.5H20V4')
    this.dropped = () => onDrop(this.move)
  }

  get corners() {
    return this.base.map(corner => movePoint(this.move, this.center, corner))
  }

  /** Поворот вместе с тем, который был у самой картинки. */
  get turn() {
    const [from, to] = this.corners
    return Math.round(angle(from, to))
  }

  get size() {
    const [leftTop, rightTop, rightBottom] = this.corners
    const meters = metersAt(latOf(leftTop.y))
    return { width: distance(leftTop, rightTop) * meters, height: distance(rightTop, rightBottom) * meters }
  }

  get handle() {
    const corners = this.corners.map(this.view.toScreen)
    const [leftTop, rightTop] = corners
    const edge = between(leftTop, rightTop)
    const middle = between(leftTop, corners[2])
    const far = distance(edge, middle) || 1
    return { edge, knob: { x: edge.x + ((edge.x - middle.x) / far) * STEM, y: edge.y + ((edge.y - middle.y) / far) * STEM } }
  }

  grab(point) {
    const { view } = this
    const corners = this.corners
    const onScreen = corners.map(view.toScreen)
    const start = { ...this.move }
    const set = patch => {
      this.move = { ...start, ...patch }
      change({})
    }
    const middle = { x: this.center.x + start.dx, y: this.center.y + start.dy }

    if (near(point, this.handle.knob)) {
      const from = angle(middle, view.fromScreen(point))
      return next => {
        const turn = start.turn + angle(middle, view.fromScreen(next)) - from
        set({ turn: ((((turn + 180) % 360) + 360) % 360) - 180 })
      }
    }
    const corner = onScreen.findIndex(at => near(point, at))
    if (corner >= 0) {
      // Противоположный угол остаётся на месте.
      const still = corners[(corner + 2) % 4]
      const before = distance(corners[corner], still)
      return next => {
        const times = Math.min(1e4 / start.scale, Math.max(1e-4 / start.scale, distance(view.fromScreen(next), still) / before, 24 / view.scale / before))
        set({
          scale: start.scale * times,
          dx: still.x + (middle.x - still.x) * times - this.center.x,
          dy: still.y + (middle.y - still.y) * times - this.center.y,
        })
      }
    }
    if (inside(point, onScreen)) {
      const from = view.fromScreen(point)
      return next => {
        const to = view.fromScreen(next)
        set({ dx: start.dx + to.x - from.x, dy: start.dy + to.y - from.y })
      }
    }
    return null
  }

  paint(context) {
    const corners = this.corners.map(this.view.toScreen)
    const { edge, knob } = this.handle
    context.beginPath()
    context.moveTo(edge.x, edge.y)
    context.lineTo(knob.x, knob.y)
    context.strokeStyle = '#eceeea'
    context.lineWidth = 2
    context.stroke()
    paintFrame(context, corners)
    paintHandle(context, knob, 22.5)
    context.save()
    context.translate(knob.x - 12, knob.y - 12)
    context.strokeStyle = '#141616'
    context.lineCap = context.lineJoin = 'round'
    context.stroke(this.turnImage)
    context.restore()

    if (!this.turn) return
    const low = between(corners[2], corners[3])
    const far = distance(edge, low) || 1
    const at = { x: low.x + ((low.x - edge.x) / far) * 24, y: low.y + ((low.y - edge.y) / far) * 24 }
    context.fillStyle = '#141616f0'
    context.beginPath()
    context.roundRect(at.x - 22, at.y - 13, 44, 26, 6)
    context.fill()
    context.fillStyle = '#eceeea'
    context.font = '500 16px "Fira Sans Condensed"'
    context.textAlign = 'center'
    context.textBaseline = 'middle'
    context.fillText(`${this.turn}°`, at.x, at.y + 1)
  }
}
