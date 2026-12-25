// Другой боец: капля его цвета. Размеры те же, что в телефоне: app/design/Drop.kt.
import { OUTLINE, unitColor } from '../lib/colors.js'
import { h } from '../lib/vdom.js'

const RADIUS = 12
/** От середины круглой части до конца носа. */
const NOSE = 19
/** Линия скругляет нос. У пустой капли она толще, чтобы цвет был виден. */
const border = old => (old ? 3 : 2)

/** Рисует каплю вокруг начала координат, нос смотрит вверх. `old`: данные устарели, `directed`: известно, куда идёт. */
export function paintAlly(context, { color, old, directed }) {
  const radius = RADIUS - border(old) / 2
  const nose = NOSE - border(old) / 2
  // Бока носа касаются круга, поэтому излома нет.
  const half = directed ? Math.acos(radius / nose) : 0
  context.beginPath()
  if (directed) context.moveTo(0, -nose)
  context.arc(0, 0, radius, half - Math.PI / 2, Math.PI * 1.5 - half)
  context.closePath()
  context.fillStyle = old ? OUTLINE : unitColor(color)
  context.fill()
  context.strokeStyle = unitColor(color)
  context.lineWidth = border(old)
  context.lineJoin = 'round'
  context.stroke()
}

/** Живой боец в списке: направления там нет. */
export const AllyIcon = (color, old) =>
  h('svg', { class: 'sign', viewBox: '0 0 32 32' },
    h('circle', {
      cx: 16, cy: 16, r: RADIUS - border(old) / 2,
      fill: old ? OUTLINE : unitColor(color), stroke: unitColor(color), 'stroke-width': border(old),
    }))
