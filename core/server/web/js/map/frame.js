// Рамка области для офлайн-карты. Стороны всегда вдоль сторон света.
import { fromPlane } from '../lib/geo.js'
import { inside, near, paintFrame } from './handles.js'

const LEAST = 48

export class Frame {
  /** `onChange(area)` зовётся, когда рамку отпустили. */
  constructor(view, onChange) {
    this.view = view
    const { left, right, bottom } = view.free
    const gap = Math.min(right - left, bottom) * 0.15
    this.from = view.fromScreen({ x: left + gap, y: gap })
    this.to = view.fromScreen({ x: right - gap, y: bottom - gap })
    this.dropped = () => onChange(this.area)
    this.dropped()
  }

  get area() {
    const [[west, north], [east, south]] = [fromPlane(this.from), fromPlane(this.to)]
    return { south, west, north, east }
  }

  get corners() {
    const { from, to } = this
    return [from, { x: to.x, y: from.y }, to, { x: from.x, y: to.y }].map(this.view.toScreen)
  }

  grab(point) {
    const { view, corners } = this
    const corner = corners.findIndex(at => near(point, at))
    if (corner >= 0) {
      return next => {
        const at = view.fromScreen(next)
        const least = LEAST / view.scale
        if (corner === 0 || corner === 3) this.from.x = Math.min(at.x, this.to.x - least)
        else this.to.x = Math.max(at.x, this.from.x + least)
        if (corner < 2) this.from.y = Math.min(at.y, this.to.y - least)
        else this.to.y = Math.max(at.y, this.from.y + least)
      }
    }
    if (!inside(point, corners)) return null
    const [from, to, start] = [{ ...this.from }, { ...this.to }, view.fromScreen(point)]
    return next => {
      const at = view.fromScreen(next)
      const [dx, dy] = [at.x - start.x, at.y - start.y]
      this.from = { x: from.x + dx, y: from.y + dy }
      this.to = { x: to.x + dx, y: to.y + dy }
    }
  }

  paint(context) {
    paintFrame(context, this.corners, { dashed: true })
  }
}
