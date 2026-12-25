// Слои: фон, следы и свои карты.
import { post, wish } from '../lib/api.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { lookAt } from '../maps/actions.js'
import { Hint, IconButton, Toggle } from '../ui/controls.js'

const BACKGROUNDS = [['map', 'Карта'], ['satellite', 'Спутник'], ['none', 'Нет']]

export const Layers = () =>
  h('section', { class: 'card', key: 'layers' },
    h('div', { class: 'head' }, h('div', { class: 'words' }, h('h2', null, 'Слои')), IconButton('close', 'Закрыть', () => change({ layers: false }))),
    Hint('Фон'),
    h('div', { class: 'backgrounds' }, BACKGROUNDS.map(([name, title]) =>
      h('button', { key: name, class: `${name} ${state.background === name ? 'on' : ''}`, onClick: () => choose(name) },
        h('i', { style: name === 'none' ? null : `background-image:url(/backgrounds/${name}.webp)` }), title))),
    !state.game.solo && Toggle('Следы всех', state.game.trailsOn, on => wish(post('/api/game', { type: 'watchTrails', on })), { low: true }),
    state.maps.length > 0 && Hint('Мои карты'),
    state.maps.map(map => h('div', { key: map.id }, Toggle(map.name, map.shown, shown => lookAt(map.id, { shown }), { low: true }))))

function choose(name) {
  localStorage.setItem('background', name)
  change({ background: name })
}
