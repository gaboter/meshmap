// Состояния бойцов: круг цвета состояния, а на нём рисунок. Размеры те же, что в телефоне: app/design/Glyph.kt.
import { colorOf, css, inkOn, TEXT } from '../lib/colors.js'
import { h } from '../lib/vdom.js'

export const ALIVE = 0
export const WOUNDED = 1
const DEAD = 2

/** Кто кнопок состояния ещё не трогал. */
export const JUST_ALIVE = { id: ALIVE, title: 'Жив', sign: 11, paint: { type: 'ready', number: 3 } }

/** Рисунки по номерам, которые ходят по сети. Названия как в icons.svg. */
const SIGNS = ['home', 'tent', 'wounded', 'mug', 'drop', 'clock', 'pause', 'flag', 'shield', 'bolt', 'key', 'status', 'battery', 'people', 'dead']
/** Нарисованы с полями, поэтому занимают весь круг. */
const WHOLE = ['wounded', 'dead']

const DIAMETER = 24
/** Сторона рисунка внутри значка: у `icons.svg` она 24. */
const VIEW = 24

const signOf = ({ sign }) => SIGNS[sign] ?? 'status'
const shareOf = name => (WHOLE.includes(name) ? 1 : 2 / 3)

/** Мёртвый важнее раненого, раненый важнее остальных. */
export const severity = ({ id }) => ({ [DEAD]: 3, [WOUNDED]: 2, [ALIVE]: 0 })[id] ?? 1

/** Слова выделяются, только когда нужна помощь: на своих цветах их было бы не прочитать. */
export const wordsColor = vitals => (severity(vitals) > 1 ? css(colorOf(vitals.paint)) : TEXT)

export function VitalsIcon(vitals) {
  const [name, color] = [signOf(vitals), colorOf(vitals.paint)]
  const side = DIAMETER * shareOf(name)
  return h('svg', { class: 'sign', viewBox: '-16 -16 32 32', style: `color:${inkOn(color)}` },
    h('circle', { r: DIAMETER / 2, fill: css(color) }),
    h('use', { href: `/icons.svg#${name}`, x: -side / 2, y: -side / 2, width: side, height: side }))
}

/** Контуры рисунков для холста. */
const shapes = new Map()

export async function loadSigns() {
  const text = await (await fetch('/icons.svg')).text()
  const icons = new DOMParser().parseFromString(text, 'image/svg+xml')
  for (const name of SIGNS) {
    shapes.set(name, [...icons.getElementById(name).children].map(path => ({
      outline: new Path2D(path.getAttribute('d')),
      rule: path.getAttribute('fill-rule') ?? 'nonzero',
      filled: path.getAttribute('fill') !== 'none',
      width: Number(path.getAttribute('stroke-width')),
      cap: path.getAttribute('stroke-linecap') ?? 'butt',
      join: path.getAttribute('stroke-linejoin') ?? 'miter',
    })))
  }
}

/** Рисует тот же значок вокруг начала координат. */
export function paintVitals(context, vitals, diameter = DIAMETER) {
  const [name, color] = [signOf(vitals), colorOf(vitals.paint)]
  context.save()
  context.beginPath()
  context.arc(0, 0, diameter / 2, 0, Math.PI * 2)
  context.fillStyle = css(color)
  context.fill()
  const scale = (diameter * shareOf(name)) / VIEW
  context.scale(scale, scale)
  context.translate(-VIEW / 2, -VIEW / 2)
  context.fillStyle = context.strokeStyle = inkOn(color)
  for (const { outline, rule, filled, width, cap, join } of shapes.get(name)) {
    if (filled) context.fill(outline, rule)
    if (width) {
      Object.assign(context, { lineWidth: width, lineCap: cap, lineJoin: join })
      context.stroke(outline)
    }
  }
  context.restore()
}
