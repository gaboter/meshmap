// Сцена: карта и всё на ней. Следит за состоянием и показывает то, что нужно открытой вкладке.
import { change, onChange, state } from '../lib/state.js'
import { boundsOf } from '../lib/geo.js'
import { playback } from '../history/playback.js'
import { moveThumb } from '../history/scale.js'
import { Drawings } from '../maps/drawings.js'
import { Placing } from '../maps/placing.js'
import { Frame } from './frame.js'
import { LiveTrails, liveMarkers, liveUnits } from './live.js'
import { Scene } from './scene.js'
import { Tracks } from './tracks.js'
import { View } from './view.js'

const HOVER_CURSOR = 'pointer'

class Stage {
  async open(container) {
    this.view = await View.open(container)
    this.tracks = new Tracks(this.view)
    this.scene = await Scene.open(this.view)
    this.trails = new LiveTrails()
    this.drawings = new Drawings(this.view)
    playback.onFrame = () => this.playFrame()
    this.listenToMouse()
    onChange(() => this.sync())
    // Место стареет само по себе, без новостей от программы.
    setInterval(() => document.hidden || change({}), 1000)
    this.sync()
  }

  sync() {
    const { view, scene } = this
    view.setBackground(state.background)
    this.drawings.show(this.visibleMaps())
    this.syncTool()
    scene.selected = state.selected
    if (state.tab !== 'history') {
      const { game } = state
      scene.units = game ? liveUnits(game, Date.now()) : []
      scene.markers = game ? liveMarkers(game) : []
      this.tracks.shown = this.trails.lines(game)
      this.showSquadOnce(game)
      view.repaint()
    } else {
      this.playFrame()
    }
  }

  playFrame() {
    if (state.tab !== 'history') return
    const { units, lines } = playback.scene()
    Object.assign(this.scene, { units, markers: [] })
    this.tracks.shown = lines
    if (playback.follow) {
      const place = playback.selected?.at(playback.at)
      // Мышь важнее: пока карту тянут, она не вырывается из руки.
      if (place && !this.view.map.dragPan.isActive()) this.view.follow(place)
    }
    moveThumb()
    this.view.repaint()
  }

  /** Карта, которую сейчас смотрят или двигают, видна, даже если она скрыта. */
  visibleMaps() {
    return state.maps.filter(map => map.shown || (state.page === 'place' && map.id === state.map)).map(map => {
      const { tool } = this.view
      return tool instanceof Placing && tool.map.id === map.id ? { ...map, shift: tool.move, opacity: tool.opacity ?? map.opacity } : map
    })
  }

  syncTool() {
    const { view } = this
    const wanted = state.link === 'on' && state.game ? (state.page === 'place' ? `place${state.map}` : state.tab === 'offline' ? 'frame' : null) : null
    if (wanted === this.wanted) return
    this.wanted = wanted
    view.setTool(null)
    if (wanted === 'frame') view.setTool(new Frame(view, area => this.onArea(area)))
    else if (wanted) this.startPlacing(wanted)
  }

  async startPlacing(wanted) {
    const map = state.maps.find(({ id }) => id === state.map)
    const content = map && await this.drawings.contentOf(map.id)
    if (content && this.wanted === wanted) this.view.setTool(new Placing(this.view, map, content, move => this.onPlace(map.id, { shift: move })))
    change({})
  }

  /** Экраны ставят сюда, что делать с новой рамкой и новым положением карты. */
  onArea = () => {}
  onPlace = () => {}

  /** Когда человек ещё не выбрал место на карте, показываем отряд. */
  showSquadOnce(game) {
    if (this.view.known) return
    const area = boundsOf(game?.players.filter(player => player.place).map(({ place }) => [place.lon, place.lat]) ?? [])
    if (!area) return
    this.view.known = true
    this.view.fit(area)
  }

  listenToMouse() {
    const { view, scene } = this
    const { map } = view
    map.on('click', event => {
      if (state.wheel) return change({ wheel: null })
      if (view.tool) return
      const hit = scene.hit(event.point)
      if (hit?.members?.length > 1) return this.zoomInto(hit.members, event.lngLat)
      change({ selected: hit ? (hit.marker ? { marker: hit.marker } : { player: hit.members[0].id }) : null, layers: false })
    })
    map.on('contextmenu', event => {
      if (state.game && state.tab !== 'history' && !view.tool) change({ wheel: { x: event.point.x, y: event.point.y, lngLat: event.lngLat } })
    })
    map.on('movestart', () => state.wheel && change({ wheel: null }))
    map.on('mousemove', event => {
      const { tool } = view
      map.getCanvas().style.cursor = tool ? (tool.grab(event.point) ? 'move' : '') : scene.hit(event.point) ? HOVER_CURSOR : ''
    })
  }

  /** Приближает так, чтобы группа распалась. */
  zoomInto(members, lngLat) {
    const { map } = this.view
    map.easeTo({ center: lngLat, around: lngLat, zoom: Math.min(map.getMaxZoom(), map.getZoom() + 2), duration: 400 })
    if (map.getZoom() >= map.getMaxZoom() - 0.1) change({ selected: { player: members[0].id } })
  }
}

export const stage = new Stage()
