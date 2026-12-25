// Живой боец: кружок его цвета. Размеры те же, что в телефоне: app/design/Ally.kt, сетка 32 на 32.
import { OUTLINE, unitColor } from '../lib/colors.js'
import { h } from '../lib/vdom.js'

const RADIUS = 7
const BORDER = 2
/** От середины знака до конца сектора. */
const REACH = 14
const ANGLE = (80 * Math.PI) / 180

/** Рисует знак вокруг начала координат, сектор смотрит вверх. `old`: данные устарели, `directed`: известно, куда идёт. */
export function paintAlly(context, { color, old, directed }) {
  const shape = (alpha, paint) => {
    context.globalAlpha = alpha
    context.beginPath()
    paint()
  }
  const sector = (fill, alpha, radius) => shape(alpha, () => {
    context.moveTo(0, 0)
    context.arc(0, 0, radius, -(Math.PI + ANGLE) / 2, -(Math.PI - ANGLE) / 2)
    context.fillStyle = fill
    context.fill()
  })
  const circle = (fill, radius) => shape(1, () => {
    context.arc(0, 0, radius, 0, Math.PI * 2)
    context.fillStyle = fill
    context.fill()
  })
  if (directed) {
    sector(OUTLINE, 0.6, REACH)
    sector(unitColor(color), old ? 0.4 : 0.65, REACH - 1)
  }
  circle(OUTLINE, RADIUS + BORDER)
  circle(unitColor(color), RADIUS)
  if (old) circle(OUTLINE, RADIUS - BORDER)
}

/** Живой боец в списке: направления там нет. */
export const AllyIcon = (color, old) =>
  h('svg', { class: 'sign', viewBox: '0 0 32 32' },
    h('circle', { cx: 16, cy: 16, r: RADIUS + BORDER, fill: OUTLINE }),
    h('circle', { cx: 16, cy: 16, r: RADIUS, fill: unitColor(color) }),
    old && h('circle', { cx: 16, cy: 16, r: RADIUS - BORDER, fill: OUTLINE }))
