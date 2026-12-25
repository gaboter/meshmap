// Сетка на местах, где карты нет: по ней видно расстояния и направление. Линии привязаны к земле.
import { latOf, metersAt } from '../lib/geo.js'

const MIN_SIDE = 60
const SIDES = [1, 2, 3, 4, 5].flatMap(power => [1, 2, 5].map(step => step * 10 ** power))

export function paintGrid(context, view) {
  const lost = view.missing.visible(view)
  if (lost?.length === 0) return
  const holes = lost
    ? lost.map(({ zoom, x, y }) => {
        const count = 2 ** zoom
        const [from, to] = [view.toScreen({ x: x / count, y: y / count }), view.toScreen({ x: (x + 1) / count, y: (y + 1) / count })]
        return [Math.floor(from.x), Math.floor(from.y), Math.ceil(to.x) - Math.floor(from.x), Math.ceil(to.y) - Math.floor(from.y)]
      })
    : [[0, 0, view.width, view.height]]

  context.save()
  context.beginPath()
  holes.forEach(hole => context.rect(...hole))
  if (lost) {
    context.fillStyle = '#121414'
    context.fill()
  }
  context.clip()
  const lat = Math.floor(latOf(view.fromScreen({ x: 0, y: view.height / 2 }).y))
  const side = SIDES.map(meters => meters / metersAt(lat)).find(side => side * view.scale >= MIN_SIDE)
  if (side) {
    const from = view.fromScreen({ x: 0, y: 0 })
    const to = view.fromScreen({ x: view.width, y: view.height })
    context.beginPath()
    for (let x = Math.ceil(from.x / side) * side; x <= to.x; x += side) {
      const at = Math.round(view.toScreen({ x, y: 0 }).x) + 0.5
      context.moveTo(at, 0)
      context.lineTo(at, view.height)
    }
    for (let y = Math.ceil(from.y / side) * side; y <= to.y; y += side) {
      const at = Math.round(view.toScreen({ x: 0, y }).y) + 0.5
      context.moveTo(0, at)
      context.lineTo(view.width, at)
    }
    context.strokeStyle = 'rgba(236, 238, 234, .14)'
    context.stroke()
  }
  context.restore()
}
