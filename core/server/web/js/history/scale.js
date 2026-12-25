// Шкала дня. Для выбранного игрока видно, когда он был на связи и в каком состоянии.
import { vitalsColors } from '../lib/colors.js'
import { h } from '../lib/vdom.js'
import { playback } from './playback.js'

const STEPS = [60, 300, 900, 1800, 3600, 7200, 10800, 21600]
const LABEL_WIDTH = 64

const clock = seconds => `${String(Math.floor(seconds / 3600) % 24).padStart(2, '0')}:${String(Math.floor(seconds / 60) % 60).padStart(2, '0')}`

export function Scale() {
  const grab = event => {
    const rail = event.currentTarget
    const { left, width } = rail.getBoundingClientRect()
    const seek = ({ clientX }) => playback.seek(playback.begin + ((clientX - left) / width) * (playback.end - playback.begin))
    rail.setPointerCapture(event.pointerId)
    seek(event)
    rail.onpointermove = seek
    rail.onpointerup = () => (rail.onpointermove = null)
  }
  return h('div', { class: 'scale', onPointerdown: grab }, h('canvas', { ref: paint }), h('div', { class: 'thumb-time', ref: thumb => (playback.thumb = thumb) }))
}

/** Двигает ползунок и часы, не пересобирая экран. */
export function moveThumb() {
  const { thumb, clock: text, at, begin, end } = playback
  if (thumb) thumb.style.left = `${((at - begin) / (end - begin)) * 100}%`
  if (text) text.textContent = clock(at)
  if (thumb?.previousSibling) paint(thumb.previousSibling)
}

function paint(canvas) {
  const { clientWidth: width, clientHeight: height } = canvas
  if (!width || !playback.day) return
  canvas.width = width * devicePixelRatio
  canvas.height = height * devicePixelRatio
  const context = canvas.getContext('2d')
  context.scale(devicePixelRatio, devicePixelRatio)
  const { begin, end, at, selected } = playback
  const x = time => ((time - begin) / (end - begin)) * width
  const piece = (from, to, color) => {
    context.fillStyle = color
    context.beginPath()
    context.roundRect(x(from), 18, Math.max(2, x(to) - x(from) - 1), 12, 3)
    context.fill()
  }
  if (selected) {
    const colors = vitalsColors(selected.color)
    selected.online.forEach(([from, to, vitals]) => piece(from, to, colors[vitals]))
  } else {
    piece(begin, end, '#3e4443')
    if (at > begin) piece(begin, at, '#eceeea')
  }

  const step = STEPS.find(step => (step / (end - begin)) * width >= LABEL_WIDTH) ?? STEPS.at(-1)
  context.font = '500 14px "Fira Sans Condensed"'
  context.fillStyle = '#a9afab'
  context.textBaseline = 'top'
  for (let time = begin; time <= end; time += step) {
    const text = clock(time)
    context.fillText(text, Math.min(x(time), width - context.measureText(text).width), 50)
  }
}
