// То, что происходит сейчас: бойцы, метки и включённые следы из состояния программы.
import { colorOf } from '../lib/colors.js'
import { name } from '../lib/format.js'
import { planeX, planeY } from '../lib/geo.js'
import { GAP, Track } from './track.js'

/** Место старше этого уже не значит, что боец там. */
const FRESH = 60_000
const isOld = (player, now) => now - player.placeAt > FRESH

const onPlane = ({ lat, lon }) => ({ x: planeX(lon), y: planeY(lat) })

export const liveUnits = (game, now) =>
  game.players.filter(player => player.place).map(player => ({
    id: player.id, ...onPlane(player.place), heading: player.heading, vitals: player.vitals, color: colorOf(player.color),
    old: isOld(player, now), name: name(player),
  }))

export const markerId = marker => `${marker.author}/${marker.slot}`

export const liveMarkers = game =>
  game.markers.map(marker => ({ id: markerId(marker), ...onPlane(marker.place), kind: marker.kind, picture: marker.picture }))

/** Следы ядро присылает целиком. Пересобираем только те, что изменились. */
export class LiveTrails {
  known = new Map()

  lines(game) {
    const players = game?.players.filter(player => player.trail.some(piece => piece.points.length > 1)) ?? []
    for (const [id, { track }] of this.known) {
      if (!players.some(player => player.id === id)) {
        track.forget()
        this.known.delete(id)
      }
    }
    return players.map(player => ({ track: this.trackOf(player) }))
  }

  trackOf({ id, trail, color }) {
    const pieces = trail.map(({ paint, points }) => ({ points, color: colorOf(paint ?? color) }))
    const mark = JSON.stringify([trail[0].points[0], trail.at(-1).points.at(-1), pieces.map(({ points, color }) => [points.length, color])])
    const known = this.known.get(id)
    if (known?.mark === mark) return known.track
    known?.track.forget()
    const track = build(pieces)
    this.known.set(id, { mark, track })
    return track
  }
}

function build(pieces) {
  const track = new Track(onPlane(pieces.find(piece => piece.points.length).points[0]), 256)
  for (const { points, color } of pieces) {
    points.forEach((place, at) => {
      const { x, y } = onPlane(place)
      track.add(x, y, track.count, at === 0 ? GAP : color)
    })
  }
  return track
}
