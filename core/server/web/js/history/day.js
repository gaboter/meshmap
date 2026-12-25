// День истории: точки и смены состояния всех игроков. Как лежат числа, описано в history/day.rs.
import { ask } from '../lib/api.js'
import { metersAt, planeX, planeY } from '../lib/geo.js'
import { GAP, Track } from '../map/track.js'

/** Дольше этого без точек значит, что связи не было. */
const SILENCE = 75
/** Место старше этого уже не значит, что боец там. */
const FRESH = 60
/** Новые точки могут прийти с опозданием, поэтому догружаем с запасом. */
const OVERLAP_MS = 10 * 60_000
export const VITALS = ['alive', 'wounded', 'dead']

export class Day {
  /** @type {Map<number, Walker>} */
  walkers = new Map()
  /** Время последней точки, секунды от начала дня. */
  last = 0
  first = Infinity

  constructor(game, from, to) {
    Object.assign(this, { game, from, to })
  }

  static async load(game, from, to) {
    const day = new Day(game, from, to)
    await day.read(from)
    return day
  }

  /** Догружает то, что пришло после прошлого раза. */
  refresh = () => this.read(Math.max(this.from, this.from + this.last * 1000 - OVERLAP_MS))

  async read(from) {
    const answer = await ask(`/api/history/points?game=${this.game}&from=${from}&to=${this.to}`)
    const { header, columns } = decode(await answer.arrayBuffer())
    const late = (header.from - this.from) / 1000
    let start = 0
    for (const player of header.players) {
      if (!this.walkers.has(player.id)) this.walkers.set(player.id, new Walker(player.id))
      const walker = this.walkers.get(player.id)
      walker.name = player.callsign || 'Без позывного'
      walker.color = player.color
      walker.add(columns, start, start + player.count, late, player.vitals.map(([since, vitals]) => [(since - this.from) / 1000, vitals]))
      start += player.count
      if (walker.track?.count) {
        this.first = Math.min(this.first, walker.track.time[0])
        this.last = Math.max(this.last, walker.track.time[walker.track.count - 1])
      }
    }
  }

  get isEmpty() {
    return this.first === Infinity
  }

  forget() {
    this.walkers.forEach(walker => walker.track?.forget())
  }
}

function decode(buffer) {
  const length = new DataView(buffer).getUint32(0, true)
  const header = JSON.parse(new TextDecoder().decode(new Uint8Array(buffer, 4, length)))
  let place = 4 + length
  const column = Type => {
    const numbers = new Type(buffer, place, header.count)
    place += numbers.byteLength
    return numbers
  }
  const columns = { at: column(Int32Array), lat: column(Int32Array), lon: column(Int32Array), heading: column(Int16Array), speed: column(Uint16Array) }
  return { header, columns }
}

/** Один игрок за день. Время в секундах от начала дня. */
export class Walker {
  /** @type {Track | null} */
  track = null
  heading = []
  speed = []
  /** Пары «с какого времени» и номер состояния. */
  vitals = []
  /** Пройдено за день и сколько не было связи, метры и секунды. */
  path = 0
  silent = 0

  constructor(id) {
    this.id = id
  }

  add(columns, start, end, late, vitals) {
    const before = this.track?.count ?? 0
    for (let at = start; at < end; at++) {
      const time = columns.at[at] / 1000 + late
      const [x, y] = [planeX(columns.lon[at] / 1e7), planeY(columns.lat[at] / 1e7)]
      if (!this.track) {
        this.track = new Track({ x, y }, Math.max(64, end - start + 16))
        this.meters = metersAt(columns.lat[at] / 1e7)
      }
      const last = this.track.count - 1
      if (last >= 0 && time <= this.track.time[last] + 1e-3) continue
      this.track.add(x, y, time, GAP)
      this.heading.push(columns.heading[at])
      this.speed.push(columns.speed[at])
    }
    const known = JSON.stringify(vitals) === JSON.stringify(this.vitals)
    this.vitals = vitals
    if (this.track) this.measure(known ? before : 0)
  }

  /** Красит куски по состоянию на их время и считает путь. */
  measure(from) {
    const { track } = this
    if (from === 0) this.path = this.silent = 0
    let state = 0
    for (let at = Math.max(1, from); at < track.count; at++) {
      const pause = track.time[at] - track.time[at - 1]
      while (state < this.vitals.length && this.vitals[state][0] <= track.time[at]) state++
      if (pause > SILENCE) {
        this.silent += pause
        track.kind[at - 1] = GAP
      } else {
        this.path += Math.hypot(track.x[at] - track.x[at - 1], track.y[at] - track.y[at - 1]) * this.meters
        track.kind[at - 1] = state ? this.vitals[state - 1][1] : 0
      }
    }
    track.uploaded = Math.min(track.uploaded, Math.max(0, from - 1))
    this.runs = null
  }

  /** Состояние и когда оно началось. */
  vitalsAt(time) {
    const found = this.vitals.findLast(([since]) => since <= time)
    return { vitals: VITALS[found?.[1] ?? 0], since: found?.[0] ?? null }
  }

  /** Где игрок был в это время. `null`: точек ещё не было. */
  at(time) {
    const { track } = this
    const at = track?.indexAt(time) ?? -1
    if (at < 0) return null
    const { vitals } = this.vitalsAt(time)
    const place = track.place(at)
    const moving = at + 1 < track.count && track.kind[at] !== GAP
    if (moving) {
      const share = (time - track.time[at]) / (track.time[at + 1] - track.time[at])
      place.x += (track.x[at + 1] - track.x[at]) * share
      place.y += (track.y[at + 1] - track.y[at]) * share
    }
    const old = !moving && time - track.time[at] > FRESH
    return { ...place, vitals, color: this.color, old, heading: this.heading[at] < 0 ? null : this.heading[at], speed: old ? 0 : this.speed[at] / 100 }
  }

  /** Куски дня `[с, до, состояние]`, когда связь была. */
  get online() {
    if (this.runs) return this.runs
    const { track } = this
    this.runs = []
    for (let at = 0; at + 1 < (track?.count ?? 0); at++) {
      const kind = track.kind[at]
      if (kind === GAP) continue
      const last = this.runs.at(-1)
      if (last && last[2] === kind && last[1] === track.time[at]) last[1] = track.time[at + 1]
      else this.runs.push([track.time[at], track.time[at + 1], kind])
    }
    return this.runs
  }
}
