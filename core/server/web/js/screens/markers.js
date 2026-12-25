// С2б: колесо меток по правой кнопке и карточка метки.
import { picture, post, wish } from '../lib/api.js'
import { age, duration } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { markerId } from '../map/live.js'
import { Button, Hint, IconButton, Metrics, Sign } from '../ui/controls.js'

const KINDS = [['infantry', 'Пехота'], ['vehicle', 'Техника'], ['mortar', 'Миномёт'], ['sniper', 'Снайпер'],
  ['danger', 'Опасность'], ['rally', 'Сбор'], ['medic', 'Медик'], ['ammo', 'Боеприпасы']]
const LIFETIME_SECS = 15 * 60
const PROLONG_MINUTES = [5, 15, 30, 60]

const [OUTER, INNER, MIDDLE, HALF_GAP, ROUND] = [159, 46, 110, 4.5, 10]

/** Доля колеса с ровной щелью между соседями и скруглёнными углами. */
const SLICE = (() => {
  const at = (radius, side) => {
    const angle = side * (Math.PI / 8) - Math.PI / 2
    const [sin, cos] = [Math.sin(angle), Math.cos(angle)]
    return [radius * cos + side * HALF_GAP * sin, radius * sin - side * HALF_GAP * cos]
  }
  const near = (radius, side, inward) => at(radius + inward, side)
  const [outLeft, outRight, inRight, inLeft] = [at(OUTER, -1), at(OUTER, 1), at(INNER, 1), at(INNER, -1)]
  const along = (side, shift) => {
    const angle = side * (Math.PI / 8) - Math.PI / 2 - (side * shift) / OUTER
    return [OUTER * Math.cos(angle), OUTER * Math.sin(angle)]
  }
  return [
    `M${near(INNER, -1, ROUND)}`, `L${near(OUTER, -1, -ROUND)}`, `Q${outLeft} ${along(-1, ROUND + HALF_GAP)}`,
    `A${OUTER} ${OUTER} 0 0 1 ${along(1, ROUND + HALF_GAP)}`, `Q${outRight} ${near(OUTER, 1, -ROUND)}`,
    `L${near(INNER, 1, ROUND)}`, `Q${inRight} ${[inRight[0] - 6, inRight[1]]}`, `L${[inLeft[0] + 6, inLeft[1]]}`, `Q${inLeft} ${near(INNER, -1, ROUND)}Z`,
  ].join('')
})()

export function Wheel({ x, y, lngLat }) {
  const put = kind => {
    change({ wheel: null })
    wish(post('/api/game', { type: 'placeMarker', lat: lngLat.lat, lon: lngLat.lng, kind, lifetimeSecs: LIFETIME_SECS }))
  }
  return h('svg', { class: 'wheel', key: 'wheel', style: `left:${x}px;top:${y}px`, viewBox: '-160 -160 320 320' },
    KINDS.map(([kind, title], number) => {
      const angle = (number * Math.PI) / 4
      const [left, top] = [MIDDLE * Math.sin(angle), -MIDDLE * Math.cos(angle)]
      return h('g', { key: kind },
        h('path', { d: SLICE, transform: `rotate(${number * 45})`, onClick: () => put(kind) }),
        h('g', { transform: `translate(${left} ${top})` },
          h('image', { href: `/signs/marker_${kind}.svg`, x: -22, y: -33, width: 44, height: 44 }),
          h('text', { y: 27 }, title)))
    }),
    h('circle', { r: 6, fill: 'var(--active)' }))
}

export const findMarker = id => state.game?.markers.find(marker => markerId(marker) === id)
const titleOf = marker => marker.title ?? KINDS.find(([kind]) => kind === marker.kind)?.[1] ?? 'Метка'

export function MarkerCard(marker) {
  const mine = marker.author === state.game.me
  const [now, close] = [Date.now(), () => change({ selected: null })]
  const total = Math.max(1, marker.expiresAt - marker.prolongedAt)
  const share = Math.min(1, Math.max(0, (marker.expiresAt - now) / total))
  const remove = () => {
    close()
    wish(post('/api/game', { type: 'removeMarker', slot: marker.slot }))
  }
  const prolong = minutes => wish(post('/api/game', { type: 'prolongMarker', author: marker.author, slot: marker.slot, bySecs: minutes * 60 }))
  return h('section', { class: 'card', key: 'marker' },
    h('div', { class: 'head' },
      marker.kind ? Sign(`marker_${marker.kind}`, 44) : h('img', { class: 'sign', style: 'width:44px;height:44px', ref: el => showPicture(el, marker.picture) }),
      h('div', { class: 'words' }, h('h2', null, titleOf(marker)), Hint(`${mine ? 'Вы' : marker.authorCallsign ?? 'Без позывного'}, ${age(now - marker.createdAt)} назад`)),
      mine && IconButton('trash', 'Убрать метку', remove, { kind: 'plain' }),
      IconButton('close', 'Закрыть', close)),
    Metrics([['Исчезнет через', duration(marker.expiresAt - now)]]),
    h('div', { class: 'progress' }, h('i', { style: `width:${share * 100}%` })),
    h('div', { class: 'options' }, PROLONG_MINUTES.map(minutes =>
      Button(minutes < 60 ? `+${minutes} мин` : '+1 час', null, () => prolong(minutes), { more: 'low' }))))
}

async function showPicture(el, name) {
  if (!name || el.shownName === name) return
  el.shownName = name
  const url = await picture(`/api/picture/${name}`)
  if (url) el.src = url
}
