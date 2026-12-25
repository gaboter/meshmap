// Свои карты под подписями обычной карты: картинки, зоны, линии и точки.
import { get, picture, writeJournal } from '../lib/api.js'
import { BELOW_LABELS } from '../map/view.js'
import { mover } from './move.js'

const FONT = ['fira_sans_condensed_regular']

export class Drawings {
  /** Что прочитано: номер карты и обещание с её содержимым. */
  contents = new Map()
  shown = new Map()

  constructor(view) {
    this.view = view
    this.map = view.map
  }

  contentOf(id) {
    if (!this.contents.has(id)) {
      this.contents.set(id, get(`/api/maps/${id}/drawing`).catch(error => {
        this.contents.delete(id)
        writeJournal(error, 'своя карта')
        return null
      }))
    }
    return this.contents.get(id)
  }

  /** Приводит карту к списку. Запросы идут друг за другом, чтобы слои не перепутались. */
  show(maps) {
    this.wanted = maps
    this.working ??= this.work().finally(() => (this.working = null))
  }

  async work() {
    while (this.wanted) {
      const maps = this.wanted
      this.wanted = null
      for (const id of [...this.shown.keys()]) if (!maps.some(map => map.id === id)) this.remove(id)
      for (const map of maps) {
        if (!this.shown.has(map.id)) await this.add(map)
        this.adjust(map)
      }
    }
  }

  async add({ id, bounds }) {
    const content = await this.contentOf(id)
    if (!content) return
    const files = await Promise.all(content.images.map((_, number) => picture(`/api/maps/${id}/images/${number}`)))
    const parts = { bounds, content, layers: [], sources: [] }
    this.shown.set(id, parts)
    const add = (name, source, ...layers) => {
      this.map.addSource(`${id}-${name}`, source)
      parts.sources.push(`${id}-${name}`)
      layers.forEach((layer, number) => {
        const layerId = `${id}-${name}-${number}`
        this.map.addLayer({ id: layerId, source: `${id}-${name}`, ...layer }, BELOW_LABELS)
        parts.layers.push([layerId, layer.type])
      })
    }
    if (content.tiles) {
      const { minZoom, maxZoom, bounds: area } = content.tiles
      const tiles = [`${location.origin}/api/maps/${id}/tiles/{z}/{x}/{y}`]
      const edge = area && { bounds: [area.west, area.south, area.east, area.north] }
      add('tiles', { type: 'raster', tiles, tileSize: 256, minzoom: minZoom, maxzoom: maxZoom, ...edge }, { type: 'raster' })
    }
    content.images.forEach(({ corners }, number) => {
      if (files[number]) add(`image${number}`, { type: 'image', url: files[number], coordinates: corners }, { type: 'raster', paint: { 'raster-fade-duration': 0 } })
    })
    if (content.areas.length) {
      add('areas', shapes([]), { type: 'fill', paint: { 'fill-color': ['get', 'fill'] } }, { type: 'line', paint: { 'line-color': ['get', 'line'], 'line-width': 2 } })
    }
    if (content.strokes.length) {
      add('strokes', shapes([]), { type: 'line', layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': ['get', 'color'], 'line-width': ['get', 'width'] } })
    }
    if (content.pins.length) {
      add('pins', shapes([]),
        { type: 'circle', paint: { 'circle-radius': 5, 'circle-color': '#eceeea', 'circle-stroke-color': '#0b0d0d', 'circle-stroke-width': 2 } },
        {
          type: 'symbol',
          layout: { 'text-field': ['get', 'title'], 'text-font': FONT, 'text-size': 14, 'text-anchor': 'left', 'text-offset': [0.7, 0] },
          paint: { 'text-color': '#eceeea', 'text-halo-color': '#0b0d0d', 'text-halo-width': 1.5 },
        })
    }
  }

  /** Прозрачность и положение меняются без новой загрузки. */
  adjust({ id, opacity, shift }) {
    const parts = this.shown.get(id)
    if (!parts) return
    if (parts.opacity !== opacity) {
      parts.opacity = opacity
      for (const [layer, type] of parts.layers) {
        const paints = { circle: ['circle-opacity', 'circle-stroke-opacity'], symbol: ['text-opacity'] }[type] ?? [`${type}-opacity`]
        paints.forEach(paint => this.map.setPaintProperty(layer, paint, opacity))
      }
    }
    const place = JSON.stringify(shift)
    if (parts.place === place) return
    parts.place = place
    const { content } = parts
    const put = mover(shift, parts.bounds)
    const source = name => this.map.getSource(`${id}-${name}`)
    content.images.forEach(({ corners }, number) => source(`image${number}`)?.setCoordinates(corners.map(put)))
    const fill = (name, features) => source(name)?.setData(collection(features))
    fill('areas', content.areas.map(({ edge, fill, line }) => feature('Polygon', [edge.map(put)], { fill, line })))
    fill('strokes', content.strokes.map(({ places, color, width }) => feature('LineString', places.map(put), { color, width })))
    fill('pins', content.pins.map(({ place, title }) => feature('Point', put(place), { title })))
  }

  remove(id) {
    const { layers, sources } = this.shown.get(id)
    layers.forEach(([layer]) => this.map.removeLayer(layer))
    sources.forEach(source => this.map.removeSource(source))
    this.shown.delete(id)
  }
}

const collection = features => ({ type: 'FeatureCollection', features })
const shapes = features => ({ type: 'geojson', data: collection(features) })
const feature = (type, coordinates, properties) => ({ type: 'Feature', geometry: { type, coordinates }, properties })
