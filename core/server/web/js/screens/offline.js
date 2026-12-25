// С4: области карты, которые останутся без интернета.
import { post, wish } from '../lib/api.js'
import { date, size } from '../lib/format.js'
import { change, state } from '../lib/state.js'
import { h } from '../lib/vdom.js'
import { stage } from '../map/stage.js'
import { Button, Field, Hint, IconButton, Space, Title, Toggle, Words } from '../ui/controls.js'
import { PlaceSearch } from './maps.js'

/** Рамка на карте и сколько она займёт. */
const wanted = { area: null, bytes: 0, tooBig: false, name: '' }

stage.onArea = async area => {
  wanted.area = area
  const answer = await post('/api/offline/estimate', area).catch(() => null)
  if (!answer || wanted.area !== area) return
  const { bytes, too_big: tooBig } = await answer.json()
  Object.assign(wanted, { bytes, tooBig })
  change({})
}

async function download() {
  const named = wanted.name.trim() || `Область ${state.offline.regions.length + 1}`
  if (await wish(post('/api/offline/download', { name: named, area: wanted.area }))) wanted.name = ''
  change({})
}

export const Offline = () => [
  Title('Офлайн-карты'),
  PlaceSearch(),
  Toggle('Сохранять просмотренное', state.offline.saveViewed, on => wish(post('/api/offline/save-viewed', { on }))),
  h('div', { class: 'scroll' }, state.offline.regions.map(Region)),
  Space(),
  Hint(wanted.tooBig ? 'Область слишком большая. Сделайте рамку меньше.' : 'Рамку на карте можно двигать и растягивать'),
  Field('Название', wanted.name, name => {
    wanted.name = name
    change({})
  }, { limit: 40 }),
  Button(wanted.tooBig ? 'Скачать область' : `Скачать область, ${size(wanted.bytes)}`, 'download', download, { kind: 'main', disabled: wanted.tooBig || !wanted.area }),
]

function Region(region) {
  const { progress } = region
  const note = progress != null
    ? `${region.waiting ? 'Ждём интернет' : 'Скачано'} ${Math.floor(progress * 100)}% из ${size(region.bytes)}`
    : region.savedAt ? `${size(region.bytes)}, ${date(region.savedAt)}` : 'Ждёт очереди'
  return h('div', { key: region.id },
    h('div', { class: 'row press', role: 'button', onClick: () => stage.view.fit(region.area) }, Words(region.name, note),
      IconButton('trash', `Удалить ${region.name}`, event => {
        event.stopPropagation()
        wish(post('/api/offline/delete', { id: region.id }))
      }, { kind: 'plain' })),
    progress != null && h('div', { class: 'progress' }, h('i', { style: `width:${progress * 100}%` })))
}
