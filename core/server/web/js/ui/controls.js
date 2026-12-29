// Детали, из которых собраны все экраны.
import { h } from '../lib/vdom.js'

export const Icon = (name, size = '') => h('svg', { class: `icon ${size}` }, h('use', { href: `/icons.svg#${name}` }))
export const Sign = (name, size) => h('img', { class: 'sign', src: `/signs/${name}.svg`, alt: '', draggable: 'false', style: size && `width:${size}px;height:${size}px` })

/** `kind`: 'main', 'danger' или ничего. */
export const Button = (text, icon, onClick, { kind = '', disabled = false, more = '' } = {}) =>
  h('button', { class: `button ${kind} ${more}`, onClick, disabled }, icon && Icon(icon), text)

export const IconButton = (icon, title, onClick, { kind = '', disabled = false, big = false } = {}) =>
  h('button', { class: `square ${kind}`, title, 'aria-label': title, onClick, disabled }, Icon(icon, big ? 'big' : ''))

export const Words = (text, note) => h('span', { class: 'words' }, h('div', null, text), note && h('div', { class: 'note' }, note))

export const Link = (text, note, onClick, { low = false } = {}) =>
  h('button', { class: `row press ${low ? 'low' : ''}`, onClick }, Words(text, note), Icon('forward'))

export const Toggle = (text, on, onChange, { note, low = false } = {}) =>
  h('button', { class: `row ${low ? 'low' : ''}`, role: 'switch', 'aria-checked': String(on), onClick: () => onChange(!on) },
    Words(text, note), h('span', { class: `toggle ${on ? 'on' : ''}` }))

/** Полоска по низу строки. `total` может быть ещё неизвестен. */
export const Progress = (done, total) => h('div', { class: 'progress' }, h('i', { style: `width:${total ? (done / total) * 100 : 0}%` }))

/** Пары «что» и «сколько». Пустые строки пропускаются. */
export const Metrics = lines => h('div', { class: 'metrics' }, lines.filter(Boolean).map(([what, value]) => h('div', null, what, h('b', null, value))))

export const Search = (placeholder, value, onInput) =>
  h('label', { class: 'search' }, Icon('search'), h('input', { placeholder, value, onInput: event => onInput(event.target.value), spellcheck: 'false' }))

export const Field = (label, value, onInput, { error, onEnter, autofocus, limit = 60 } = {}) =>
  h('label', { class: `field ${error ? 'wrong' : ''}` }, label,
    h('input', {
      value, autofocus, maxlength: limit, spellcheck: 'false', autocomplete: 'off',
      onInput: event => onInput(event.target.value),
      onKeydown: event => event.key === 'Enter' && onEnter?.(),
    }),
    error && h('span', { class: 'error' }, error))

export const Title = (text, note) => h('div', { class: 'words' }, h('h1', { title: text }, text), note && h('p', { class: 'hint' }, note))
export const Back = (text, onBack) => h('div', { class: 'top' }, IconButton('back', 'Назад', onBack, { big: true }), h('h1', { title: text }, text))
export const Hint = text => h('p', { class: 'hint' }, text)
export const Space = () => h('div', { class: 'space' })

/** Ползунок со ступенями. Значение написано на самой ручке, остальные подписаны под шкалой. */
export function Steps(steps, value, onChange, label = String) {
  const at = Math.max(0, steps.indexOf(value))
  const grab = event => {
    const rail = event.currentTarget
    const { left, width } = rail.getBoundingClientRect()
    const set = ({ clientX }) => {
      const place = Math.floor(((clientX - left) / width) * steps.length)
      onChange(steps[Math.min(steps.length - 1, Math.max(0, place))])
    }
    rail.setPointerCapture(event.pointerId)
    set(event)
    rail.onpointermove = set
    rail.onlostpointercapture = () => (rail.onpointermove = null)
  }
  const press = event => {
    const step = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 }[event.key]
    const next = step && steps[at + step]
    if (next === undefined) return
    event.preventDefault()
    onChange(next)
  }
  return h('div', {
    class: 'steps', style: `--count:${steps.length};--at:${at}`, tabindex: '0', role: 'slider',
    'aria-valuemin': steps[0], 'aria-valuemax': steps.at(-1), 'aria-valuenow': value, 'aria-valuetext': label(value),
    onPointerdown: grab, onKeydown: press,
  },
  steps.map((step, place) => h('span', { class: place === at ? 'on' : '' }, label(step))), h('b', null, label(steps[at])))
}

const RACK = 'M4 4H18C19.1 4 20 4.9 20 6V9C20 10.1 19.1 11 18 11H4C2.9 11 2 10.1 2 9V6C2 4.9 2.9 4 4 4ZM4 13H18C19.1 13 20 13.9 20 15V18C20 19.1 19.1 20 18 20H4C2.9 20 2 19.1 2 18V15C2 13.9 2.9 13 4 13ZM6 7.5H6.01M6 16.5H6.01M10 7.5H12M10 16.5H12'
const line = { fill: 'none', stroke: 'currentColor', 'stroke-width': 2, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }

/** Стрелки загораются, когда меняются `sent` и `received`. */
export const ServerIcon = ({ sent = 0, received = 0, lost = false } = {}) =>
  h('svg', { width: 38, height: 24, viewBox: '0 0 38 24' }, h('path', { d: RACK, ...line }),
    lost
      ? h('path', { d: 'M29 9L35 15M35 9L29 15', ...line })
      : [h('path', { key: `up${sent}`, class: 'lit', d: 'M31 7L28 4L25 7M28 4V11', ...line }),
        h('path', { key: `down${received}`, class: 'lit', d: 'M37 17L34 20L31 17M34 20V13', ...line })])

export const WavesIcon = () =>
  h('svg', { width: 24, height: 24, viewBox: '0 0 32 32' },
    h('circle', { cx: 16, cy: 16, r: 2.67, fill: 'currentColor' }),
    h('path', {
      ...line, 'stroke-width': 2.53,
      d: 'M10.67 10.67C9.27 12.09 8.48 14 8.48 16C8.48 18 9.27 19.91 10.67 21.33M21.33 10.67C22.73 12.09 23.52 14 23.52 16C23.52 18 22.73 19.91 21.33 21.33M6.67 6.67C4.19 9.15 2.8 12.49 2.8 16C2.8 19.51 4.19 22.85 6.67 25.33M25.33 6.67C27.81 9.15 29.2 12.49 29.2 16C29.2 19.51 27.81 22.85 25.33 25.33',
    }))

/** QR рисуем сами: программа прислала квадраты строкой из нулей и единиц. */
export function QrCode(qr, side) {
  const quiet = 4
  const draw = canvas => {
    if (!qr || canvas.drawn === qr.cells + side) return
    canvas.drawn = qr.cells + side
    // Клетка занимает целое число точек, иначе между клетками видны щели.
    const cell = Math.max(1, Math.floor((side * devicePixelRatio) / (qr.side + quiet * 2)))
    canvas.width = canvas.height = cell * (qr.side + quiet * 2)
    const context = canvas.getContext('2d')
    context.fillStyle = '#fff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.fillStyle = '#000'
    for (let at = 0; at < qr.cells.length; at++) {
      if (qr.cells[at] === '1') context.fillRect((quiet + (at % qr.side)) * cell, (quiet + Math.floor(at / qr.side)) * cell, cell, cell)
    }
  }
  return h('canvas', { class: 'qr', style: `width:${side}px`, ref: draw, role: 'img', 'aria-label': 'Код для телефона' })
}
