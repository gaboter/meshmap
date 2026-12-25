// Как подвинута своя карта. Программа считает так же, см. maps/drawing.rs.
import { fromPlane, toPlane } from '../lib/geo.js'

const RADIANS = Math.PI / 180

/** Середина, вокруг которой карту поворачивают и растягивают. */
export function centerOf({ south, west, north, east }) {
  const [from, to] = [toPlane([west, north]), toPlane([east, south])]
  return { x: (from.x + to.x) / 2, y: (from.y + to.y) / 2 }
}

export function movePoint({ scale, turn, dx, dy }, center, { x, y }) {
  const [sin, cos] = [Math.sin(turn * RADIANS), Math.cos(turn * RADIANS)]
  const [left, top] = [x - center.x, y - center.y]
  return { x: center.x + dx + scale * (left * cos - top * sin), y: center.y + dy + scale * (left * sin + top * cos) }
}

/** Возвращает функцию, которая переносит место `[долгота, широта]`. */
export function mover(move, bounds) {
  const center = bounds && centerOf(bounds)
  const same = !bounds || (move.scale === 1 && move.turn === 0 && move.dx === 0 && move.dy === 0)
  return same ? place => place : place => fromPlane(movePoint(move, center, toPlane(place)))
}

export function cornersOf({ south, west, north, east }) {
  return [[west, north], [east, north], [east, south], [west, south]]
}
