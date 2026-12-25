// Что можно сделать со своими картами.
import { ask, picture, post, wish } from '../lib/api.js'
import { boundsOf, latOf, lonOf } from '../lib/geo.js'
import { change, onChange, openTab, state, tell } from '../lib/state.js'
import { stage } from '../map/stage.js'
import { cornersOf, mover } from './move.js'

const KINDS = /\.(kmz|kml|mbtiles|pmtiles|png|jpe?g)$/i

export const lookAt = (id, look) => wish(post(`/api/maps/${id}/look`, look))
export const thumbnail = id => picture(`/api/maps/${id}/thumbnail`)

export function pickFile() {
  const input = Object.assign(document.createElement('input'), { type: 'file', accept: '.kmz,.kml,.mbtiles,.pmtiles,.png,.jpg,.jpeg' })
  input.onchange = () => input.files[0] && addFile(input.files[0])
  input.click()
}

export async function addFile(file) {
  if (!KINDS.test(file.name)) return tell('Подойдёт KMZ, KML, MBTiles, PMTiles, PNG или JPG.')
  const { view } = stage
  const { left, right, x, y } = view.free
  const middle = view.fromScreen({ x, y })
  // Картинка ложится посреди видимой части карты, дальше её двигает человек.
  const spot = { name: file.name, lon: lonOf(middle.x), lat: latOf(middle.y), span: ((right - left) * 0.6) / view.scale }
  openTab('maps', { adding: file.name })
  let id
  const added = await wish(ask(`/api/maps?${new URLSearchParams(spot)}`, { method: 'POST', body: file }).then(async answer => (id = await answer.json())))
  change({ adding: null })
  if (!added) return
  const map = await appear(id)
  if (/\.(png|jpe?g)$/i.test(file.name)) change({ tab: 'maps', page: 'place', map: id })
  else goToMap(map)
}

/** Ждёт, пока новая карта придёт вместе с состоянием программы. */
function appear(id) {
  const find = () => state.maps.find(map => map.id === id)
  return new Promise(done => {
    if (find()) return done(find())
    const wait = () => find() && done(find())
    onChange(wait)
  })
}

export function goToMap(map) {
  if (!map.bounds) return
  const area = boundsOf(cornersOf(map.bounds).map(mover(map.shift, map.bounds)))
  stage.view.fit(area)
}

export async function removeMap(id) {
  change({ page: null, map: null })
  await wish(ask(`/api/maps/${id}`, { method: 'DELETE' }))
}

export const sendMap = id => wish(ask(`/api/maps/${id}/send`, { method: 'POST' }))
export const stopSending = id => wish(ask(`/api/maps/${id}/send`, { method: 'DELETE' }))

/** Файл можно просто бросить в окно. */
export function listenToDrops() {
  let depth = 0
  const withFile = event => event.dataTransfer?.types.includes('Files') && state.game
  const show = on => state.dropping !== on && change({ dropping: on })
  addEventListener('dragenter', event => withFile(event) && (depth++, show(true)))
  addEventListener('dragleave', event => withFile(event) && --depth <= 0 && ((depth = 0), show(false)))
  addEventListener('dragover', event => event.preventDefault())
  addEventListener('drop', event => {
    event.preventDefault()
    depth = 0
    show(false)
    const [file] = event.dataTransfer?.files ?? []
    if (file && state.game) addFile(file)
  })
}
