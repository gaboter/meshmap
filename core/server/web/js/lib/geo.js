// Весь мир лежит в квадрате от 0 до 1, ось y вниз. Так же считает программа, см. maps/drawing.rs.

const RADIANS = Math.PI / 180
const EARTH = 40075016.686

export const planeX = lon => (lon + 180) / 360
export function planeY(lat) {
  const angle = Math.min(Math.max(lat, -85.051), 85.051) * RADIANS
  return (1 - Math.log(Math.tan(angle) + 1 / Math.cos(angle)) / Math.PI) / 2
}
export const toPlane = ([lon, lat]) => ({ x: planeX(lon), y: planeY(lat) })
export const lonOf = x => x * 360 - 180
export const latOf = y => Math.atan(Math.sinh(Math.PI * (1 - 2 * y))) / RADIANS
export const fromPlane = ({ x, y }) => [lonOf(x), latOf(y)]

/** Сколько метров в единице плоскости на этой широте. */
export const metersAt = lat => EARTH * Math.cos(lat * RADIANS)

/** Охватывает точки `[долгота, широта]`. */
export function boundsOf(places) {
  const area = { south: 90, west: 180, north: -90, east: -180 }
  for (const [lon, lat] of places) {
    area.south = Math.min(area.south, lat)
    area.north = Math.max(area.north, lat)
    area.west = Math.min(area.west, lon)
    area.east = Math.max(area.east, lon)
  }
  return places.length ? area : null
}
