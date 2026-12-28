// Те же слова и числа, что в телефоне: app/design/Format.kt.

const two = number => String(number).padStart(2, '0')
const tenths = number => String(Math.round(number * 10) / 10).replace('.', ',')

export function plural(count, one, few, many) {
  const [tens, last] = [count % 100, count % 10]
  if (tens >= 11 && tens <= 14) return `${count} ${many}`
  if (last === 1) return `${count} ${one}`
  return `${count} ${last >= 2 && last <= 4 ? few : many}`
}

/** «8 с», «6 мин», «3 ч», «2 дня». */
export function age(ms) {
  const seconds = Math.max(0, Math.floor(ms / 1000))
  if (seconds < 60) return `${seconds} с`
  if (seconds < 3600) return `${Math.floor(seconds / 60)} мин`
  if (seconds < 86400) return `${Math.floor(seconds / 3600)} ч`
  return plural(Math.floor(seconds / 86400), 'день', 'дня', 'дней')
}

export const ago = ms => `${age(ms)} назад`

/** «3 ч 10 мин», «4 мин», «20 с». */
export function duration(ms) {
  const minutes = Math.floor(ms / 60000)
  if (minutes < 1) return `${Math.max(0, Math.floor(ms / 1000))} с`
  return minutes < 60 ? `${minutes} мин` : `${Math.floor(minutes / 60)} ч ${two(minutes % 60)} мин`
}

export const length = meters => (meters < 1000 ? `${Math.round(meters)} м` : `${tenths(meters / 1000)} км`)

/** «1,4 × 0,9 км», «800 × 350 м». */
export function area(width, height) {
  const far = Math.max(width, height) >= 1000
  const [across, down] = [width, height].map(meters => (far ? tenths(meters / 1000) : Math.round(meters)))
  return `${across} × ${down} ${far ? 'км' : 'м'}`
}

function measure(bytes) {
  const megabytes = bytes / 1048576
  if (megabytes < 1) return [Math.ceil(bytes / 1024), 'КБ']
  if (megabytes >= 1024) return [tenths(megabytes / 1024), 'ГБ']
  return [megabytes < 10 ? tenths(megabytes) : Math.round(megabytes), 'МБ']
}

export const size = bytes => measure(bytes).join(' ')

/** «34 из 58 МБ», «120 МБ из 1 ГБ». */
export function outOf(done, total) {
  const [[part, unit], [, whole]] = [measure(done), measure(total)]
  return `${part}${unit === whole ? '' : ` ${unit}`} из ${size(total)}`
}

const MONTHS = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря']

export const time = at => `${two(new Date(at).getHours())}:${two(new Date(at).getMinutes())}`
export const day = at => `${new Date(at).getDate()} ${MONTHS[new Date(at).getMonth()]}`
export const date = at => `${two(new Date(at).getDate())}.${two(new Date(at).getMonth() + 1)}.${new Date(at).getFullYear()}`

/** «24 декабря» или «22–24 декабря». */
export function days(from, to) {
  if (day(from) === day(to)) return day(from)
  const sameMonth = new Date(from).getMonth() === new Date(to).getMonth()
  return sameMonth ? `${new Date(from).getDate()}–${day(to)}` : `${day(from)} – ${day(to)}`
}

export const name = player => player.callsign ?? 'Без позывного'
