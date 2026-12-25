// Проигрыватель истории: какой день открыт, который час и кто виден.
import { get, writeJournal } from '../lib/api.js'
import { change, state, tell } from '../lib/state.js'
import { Day } from './day.js'

const DAY_MS = 24 * 3600 * 1000
const REFRESH_MS = 5000
/** Список игроков обновляется реже, чем карта: глазу хватает, а кадры не пропадают. */
const LIST_MS = 250
export const SPEEDS = [1, 10, 30, 120]
export const SPANS = [['15 мин', 15 * 60], ['1 час', 3600], ['Весь день', Infinity]]

const startOfDay = at => new Date(at).setHours(0, 0, 0, 0)

class Playback {
  /** Начала дней, за которые есть точки. */
  days = []
  start = null
  /** @type {Day | null} */
  day = null
  /** Секунды от начала дня. */
  at = 0
  playing = false
  speed = 30
  span = 3600
  hidden = new Set()
  only = false
  follow = false
  /** Зовётся на каждом кадре, пока идёт время: двигает карту и ползунок. */
  onFrame = () => {}

  /** Открывает последний день, за который что-то есть. */
  async open(game) {
    if (this.game !== game) this.hidden.clear()
    this.game = game
    const shift = -new Date().getTimezoneOffset() * 60_000
    this.days = await get(`/api/history/days?game=${game}&shift=${shift}`).catch(() => [])
    await this.show(this.days.at(-1) ?? startOfDay(Date.now()))
    clearInterval(this.refreshing)
    this.refreshing = setInterval(() => this.refresh(), REFRESH_MS)
  }

  close() {
    clearInterval(this.refreshing)
    this.playing = false
    this.day?.forget()
    this.day = this.start = null
    this.only = this.follow = false
  }

  async show(start) {
    this.playing = false
    this.start = start
    const day = await Day.load(this.game, start, start + DAY_MS).catch(error => {
      writeJournal(error, 'история')
      tell('История не прочиталась.')
      return new Day(this.game, start, start + DAY_MS)
    })
    // Пока день читался, могли открыть другой или уйти.
    if (this.start !== start) return day.forget()
    this.day?.forget()
    this.day = day
    this.at = this.end
    this.update()
  }

  get isToday() {
    return this.start === startOfDay(Date.now())
  }

  /** Края шкалы. Начало на ровном часе, а сегодня конец это сейчас. */
  get begin() {
    return this.day?.isEmpty === false ? Math.floor(this.day.first / 3600) * 3600 : 0
  }
  get end() {
    if (this.isToday) return (Date.now() - this.start) / 1000
    return Math.max(this.day?.last ?? 0, this.begin + 60)
  }

  neighbour(step) {
    const days = [...new Set([...this.days, startOfDay(Date.now())])].sort((a, b) => a - b)
    return days[days.indexOf(this.start) + step] ?? null
  }

  toggle() {
    if (!this.playing && this.at >= this.end - 1) this.at = this.begin
    this.playing = !this.playing
    if (this.playing) this.run()
    this.update()
  }

  run() {
    let [before, listed] = [performance.now(), 0]
    const frame = now => {
      if (!this.playing) return
      this.at = Math.min(this.end, this.at + ((now - before) / 1000) * this.speed)
      before = now
      if (this.at >= this.end) this.playing = false
      if (now - listed > LIST_MS || !this.playing) {
        listed = now
        change({})
      }
      this.onFrame()
      requestAnimationFrame(frame)
    }
    requestAnimationFrame(frame)
  }

  seek(at) {
    this.at = Math.min(this.end, Math.max(this.begin, at))
    this.update()
  }

  update() {
    change({})
    this.onFrame()
  }

  set(patch) {
    Object.assign(this, patch)
    this.update()
  }

  setHidden(id, on) {
    if (on) this.hidden.add(id)
    else this.hidden.delete(id)
    this.update()
  }

  async refresh() {
    if (!this.day || !this.isToday || document.hidden) return
    const [day, atEnd] = [this.day, this.end - this.at < 10]
    await day.refresh().catch(() => {})
    if (day !== this.day) return
    if (atEnd && !this.playing) this.at = this.end
    this.update()
  }

  /** Игроки для списка: сначала те, у кого есть точки. */
  get walkers() {
    return [...(this.day?.walkers.values() ?? [])]
      .sort((a, b) => !a.track - !b.track || a.name.localeCompare(b.name, 'ru', { numeric: true }))
  }

  get selected() {
    return this.day?.walkers.get(state.selected?.player)
  }

  /** Бойцы и следы на этот час. */
  scene() {
    const { selected } = this
    const [units, lines] = [[], []]
    for (const walker of this.day?.walkers.values() ?? []) {
      if (!walker.track || this.hidden.has(walker.id) || (this.only && selected && walker !== selected)) continue
      const pale = !!selected && walker !== selected
      const unit = walker.at(this.at)
      if (unit) units.push({ id: walker.id, name: walker.name, pale, ...unit })
      lines.push({ track: walker.track, color: walker.color, from: Math.max(0, this.at - this.span), to: this.at, pale })
    }
    return { units, lines }
  }
}

export const playback = new Playback()
