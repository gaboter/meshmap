// С9–С9б: справка. Что это за программа, какая версия и не вышла ли новая.
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { IconButton } from '../ui/controls.js'
import { startCheck, UpdateStatus } from './update.js'

export const HelpButton = () => h('div', { class: 'help', key: 'help-button' }, IconButton('help', 'Справка', open, { kind: 'plain' }))

function open() {
  change({ dialog: 'help' })
  startCheck()
}

/** Фокус, Esc и возврат фокуса на кнопку берёт на себя сам браузер. */
export const HelpDialog = () =>
  h('dialog', {
    class: 'modal', key: 'help', 'aria-label': 'Справка', ref: showModal,
    onClick: event => event.target === event.currentTarget && event.currentTarget.close(),
    onClose: () => change({ dialog: null }),
  },
  h('section', { class: 'card dialog' },
    h('div', { class: 'head' },
      h('div', { class: 'words' }, h('h2', null, 'meshmap'), h('p', { class: 'hint' }, `Версия ${state.program.version}`)),
      IconButton('close', 'Закрыть', event => event.currentTarget.closest('dialog').close())),
    h('p', null, 'Карта, на которой отряд видит друг друга. Телефоны передают места и метки по Bluetooth, интернет для этого не нужен.'),
    h('p', null, 'Эта программа показывает весь отряд на компьютере и связывает тех, до кого Bluetooth не достаёт.'),
    UpdateStatus()))

/** Показать окно можно, только когда оно уже на странице. */
const showModal = el => queueMicrotask(() => el.isConnected && !el.open && el.showModal())
