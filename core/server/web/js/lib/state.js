// Состояние страницы. Разделы program, game, server, tunnel, maps, update присылает программа, остальное выбирает человек.

export const state = {
  /** `null`, пока программа не ответила. */
  program: null,
  game: null,
  server: null,
  tunnel: null,
  maps: [],
  update: { phase: 'idle' },

  /** Связь страницы с программой: 'waiting', 'on', 'lost' или 'stranger', если ключ не подошёл. */
  link: 'waiting',
  /** Когда связь пропала. */
  lostAt: null,
  tab: 'players',
  /** Экран внутри вкладки: 'pace', 'tunnel', 'map', 'place'. */
  page: null,
  /** Карта, которую смотрят или двигают. */
  map: null,
  /** Частота обмена, которую правят, но ещё не раздали: `{ over, rule }`, где `over` это `setAt` прежней. */
  paceDraft: null,
  /** Кто выбран на карте: `{ player }` или `{ marker }`. */
  selected: null,
  /** Экран до входа в отряд: `null`, 'new' или 'games'. */
  start: null,
  dialog: null,
  fullCode: false,
  layers: false,
  search: '',
  /** Точка, вокруг которой открыто колесо меток. */
  wheel: null,
  dropping: false,
  /** Имя файла, который сейчас добавляется. */
  adding: null,
  /** Что нашёл поиск места. */
  found: null,
  /** Отряд создаётся или открывается. */
  busy: false,
  notice: null,
  background: localStorage.getItem('background') ?? 'map',
}

const listeners = new Set()
let planned = null

/** Меняет состояние. Экран обновится на ближайшем кадре, сколько бы раз его ни меняли, и тогда выполнится обещание. */
export function change(patch) {
  Object.assign(state, patch)
  // Кадров нет, пока вкладка в фоне, а состояние должно дойти и до неё.
  const frame = document.hidden ? work => setTimeout(work, 50) : requestAnimationFrame
  planned ??= new Promise(done => frame(() => {
    planned = null
    listeners.forEach(listener => listener(state))
    done()
  }))
  return planned
}

export const onChange = listener => listeners.add(listener)

/** Открывает вкладку с её первого экрана. */
export const openTab = (tab, more) => change({ tab, page: null, paceDraft: null, map: null, search: '', found: null, selected: null, layers: false, ...more })

let hiding
/** Короткое сообщение над картой. */
export function tell(text) {
  change({ notice: text })
  clearTimeout(hiding)
  hiding = setTimeout(() => change({ notice: null }), 5000)
}
