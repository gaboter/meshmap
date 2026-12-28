// Боец на карте: капля его цвета. Размеры те же, что в телефоне: app/design/Drop.kt.
import { css, OUTLINE } from '../lib/colors.js'

const RADIUS = 12
/** От середины круглой части до конца носа. */
const NOSE = 19

/** Рисует каплю вокруг начала координат, нос смотрит вверх. `old`: данные устарели, `directed`: известно, куда идёт. */
export function paintAlly(context, { color, old, directed }) {
  // Линия скругляет нос. У пустой капли она толще, чтобы цвет был виден.
  const border = old ? 3 : 2
  const radius = RADIUS - border / 2
  const nose = NOSE - border / 2
  // Бока носа касаются круга, поэтому излома нет.
  const half = directed ? Math.acos(radius / nose) : 0
  context.beginPath()
  if (directed) context.moveTo(0, -nose)
  context.arc(0, 0, radius, half - Math.PI / 2, Math.PI * 1.5 - half)
  context.closePath()
  context.fillStyle = old ? OUTLINE : css(color)
  context.fill()
  context.strokeStyle = css(color)
  context.lineWidth = border
  context.lineJoin = 'round'
  context.stroke()
}
