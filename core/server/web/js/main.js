// Начало страницы: карта, связь с программой и экраны.
import { listen, writeJournal } from './lib/api.js'
import { change, onChange, state } from './lib/state.js'
import { render } from './lib/vdom.js'
import { playback } from './history/playback.js'
import { stage } from './map/stage.js'
import { listenToDrops } from './maps/actions.js'
import { App, pageClass } from './screens/app.js'

addEventListener('error', event => writeJournal(event.message, `${event.filename}:${event.lineno}`))
addEventListener('unhandledrejection', event => writeJournal(event.reason?.stack ?? event.reason, 'promise'))

const page = document.getElementById('page')

/** История открывается вместе со своей вкладкой и освобождает память, когда с неё ушли. */
let opened = null
function followHistory() {
  const wanted = state.tab === 'history' && state.game && !state.game.solo ? state.game.id : null
  if (wanted === opened) return
  opened = wanted
  if (wanted === null) playback.close()
  else playback.open(wanted)
}

function show() {
  followHistory()
  document.body.className = pageClass()
  document.title = state.game && !state.game.solo ? `${state.game.name}, meshmap` : 'meshmap'
  render(page, App())
}

addEventListener('keydown', event => {
  if (event.key === 'Escape') {
    const open = ['wheel', 'dialog', 'fullCode', 'layers', 'selected'].find(name => state[name])
    if (open) change({ [open]: null })
  }
  if (event.code === 'Space' && state.tab === 'history' && playback.day && !['INPUT', 'BUTTON'].includes(event.target.tagName)) {
    event.preventDefault()
    playback.toggle()
  }
})

onChange(show)
listen()
await document.fonts.load('500 14px "Fira Sans Condensed"', 'Я')
await stage.open(document.getElementById('map'))
listenToDrops()
