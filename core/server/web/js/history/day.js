// День истории: точки и смены состояния всех игроков. Как лежат числа, описано в history/day.rs.
import { ask } from '../lib/api.js'
import { colorOf } from '../lib/colors.js'
import { metersAt, planeX, planeY } from '../lib/geo.js'
import { GAP, Track } from '../map/track.js'
import { ALIVE, JUST_ALIVE } from '../ui/vitals.js'

/** Место старше этого уже не значит, что боец там, если частоту обмена не меняли. */
const FRESH = 60
/** На столько ещё опаздывают точки. Дольше значит, что связи не было. То же в state/src/world.rs. */
const LATE = 15
/** Новые точки могут прийти с опозданием, поэтому догружаем с запасом. */
const OVERLAP_MS = 10 * 60_000

export class Day {
  /** @type {Map<number, Walker>} */
  walkers = new Map()
  /** Пары «с какого времени» и через сколько секунд место устаревает. */
  paces = []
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
    this.paces = header.paces.map(([since, fresh]) => [(since - this.from) / 1000, fresh])
    let start = 0
    for (const player of header.players) {
      if (!this.walkers.has(player.id)) this.walkers.set(player.id, new Walker(player.id, this))
      const walker = this.walkers.get(player.id)
      walker.name = player.callsign || 'Без позывного'
      const vitals = player.vitals.map(([since, id]) => [(since - this.from) / 1000, id])
      const changed = walker.dress(colorOf(player.color), vitals, player.looks)
      walker.add(columns, start, start + player.count, late, changed)
      start += player.count
      if (walker.track?.count) {
        this.first = Math.min(this.first, walker.track.time[0])
        this.last = Math.max(this.last, walker.track.time[walker.track.count - 1])
      }
    }
  }

  /** Через сколько секунд место устаревало в это время. */
  freshAt(time) {
    return this.paces.findLast(([since]) => since <= time)?.[1] ?? FRESH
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
  const columns = { at: column(Int32Array), lat: column(Int32Array), lon: column(Int32Array), course: column(Int16Array), speed: column(Uint16Array) }
  return { header, columns }
}

/** Один игрок за день. Время в секундах от начала дня. */
class Walker {
  /** @type {Track | null} */
  track = null
  course = []
  speed = []
  /** Пары «с какого времени» и номер состояния, а по номеру его вид. */
  vitals = []
  looks = new Map()
  /** Пройдено за день и сколько не было связи, метры и секунды. */
  path = 0
  silent = 0

  constructor(id, day) {
    Object.assign(this, { id, day })
  }

  /** Запоминает цвет и состояния. Возвращает, изменилось ли что-то. */
  dress(color, vitals, looks) {
    const before = JSON.stringify([this.color, this.vitals, ...this.looks.values()])
    this.color = color
    // При догрузке приходят только последние состояния, прежние остаются.
    if (vitals.length) this.vitals = [...this.vitals.filter(([since]) => since < vitals[0][0]), ...vitals]
    looks.forEach(look => this.looks.set(look.id, look))
    return JSON.stringify([this.color, this.vitals, ...this.looks.values()]) !== before
  }

  /** `repaint`: изменились цвета, поэтому красить надо весь след. */
  add(columns, start, end, late, repaint) {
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
      this.course.push(columns.course[at])
      this.speed.push(columns.speed[at])
    }
    if (this.track) this.measure(repaint ? 0 : before)
  }

  /** Красит куски по состоянию на их время и считает путь. */
  measure(from) {
    const { track } = this
    if (from === 0) this.path = this.silent = 0
    let state = 0
    for (let at = Math.max(1, from); at < track.count; at++) {
      const pause = track.time[at] - track.time[at - 1]
      while (state < this.vitals.length && this.vitals[state][0] <= track.time[at]) state++
      if (pause > Math.max(this.day.freshAt(track.time[at - 1]), this.day.freshAt(track.time[at])) + LATE) {
        this.silent += pause
        track.color[at - 1] = GAP
      } else {
        this.path += Math.hypot(track.x[at] - track.x[at - 1], track.y[at] - track.y[at - 1]) * this.meters
        track.color[at - 1] = this.colorIn(this.vitals[state - 1]?.[1])
      }
    }
    track.uploaded = Math.min(track.uploaded, Math.max(0, from - 1))
    this.runs = null
  }

  /** Цвет следа в этом состоянии. Живой идёт своим цветом. */
  colorIn(id = ALIVE) {
    return id === ALIVE ? this.color : colorOf(this.looks.get(id).paint)
  }

  /** Состояние и когда оно началось. */
  vitalsAt(time) {
    const found = this.vitals.findLast(([since]) => since <= time)
    return { vitals: this.looks.get(found?.[1]) ?? JUST_ALIVE, since: found?.[0] ?? null }
  }

  /** Где игрок был в это время. `null`: точек ещё не было. */
  at(time) {
    const { track } = this
    const at = track?.indexAt(time) ?? -1
    if (at < 0) return null
    const { vitals } = this.vitalsAt(time)
    const place = track.place(at)
    const moving = at + 1 < track.count && track.color[at] !== GAP
    if (moving) {
      const share = (time - track.time[at]) / (track.time[at + 1] - track.time[at])
      place.x += (track.x[at + 1] - track.x[at]) * share
      place.y += (track.y[at + 1] - track.y[at]) * share
    }
    const old = !moving && time - track.time[at] > this.day.freshAt(time)
    return { ...place, vitals, color: this.color, old, heading: this.course[at] < 0 ? null : this.course[at], speed: old ? 0 : this.speed[at] / 100 }
  }

  /** Куски дня `[с, до, цвет]`, когда связь была. */
  get online() {
    if (this.runs) return this.runs
    const { track } = this
    this.runs = []
    for (let at = 0; at + 1 < (track?.count ?? 0); at++) {
      const color = track.color[at]
      if (color === GAP) continue
      const last = this.runs.at(-1)
      if (last && last[2] === color && last[1] === track.time[at]) last[1] = track.time[at + 1]
      else this.runs.push([track.time[at], track.time[at + 1], color])
    }
    return this.runs
  }
}
