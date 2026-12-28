package app.meshmap.feature.tracks

import androidx.compose.ui.graphics.Color
import app.meshmap.atlas.MapLayers
import app.meshmap.atlas.MyMap
import app.meshmap.engine.Place
import app.meshmap.engine.Track
import app.meshmap.engine.TrackPoint
import app.meshmap.engine.Vitals
import app.meshmap.geo.Drawing
import app.meshmap.geo.Pin
import app.meshmap.geo.TileSource
import app.meshmap.map.MapScene
import kotlin.test.Test
import kotlin.test.assertEquals

class TrackSceneTest {

    private val color = { _: Vitals -> Color.White }

    @Test
    fun only_layers_are_shown_until_the_track_is_read() {
        val drawing = Drawing(pins = listOf(Pin(Place(0.0, 0.0), "Штаб")))
        val layers = MapLayers(background = null, listOf(MyMap("a", "a.kmz", addedAt = 0, shown = true, drawing, thumbnail = null, opacity = 0.5f)))
        assertEquals(
            MapScene(background = null, drawings = listOf(drawing), opacities = mapOf(drawing to 0.5f)),
            buildScene(layers, playback = null, time = 0, color),
        )
    }

    @Test
    fun track_lies_over_the_layers() {
        val playback = Playback(Track(emptyList(), listOf(TrackPoint(0, Place(0.0, 0.0), Vitals.ALIVE), TrackPoint(10, Place(1.0, 0.0), Vitals.ALIVE))))
        assertEquals(
            MapScene(background = TileSource.Satellite, units = listOf(playback.at(5)), trails = playback.trails(5, color)),
            buildScene(MapLayers(TileSource.Satellite), playback, time = 5, color),
        )
    }
}
