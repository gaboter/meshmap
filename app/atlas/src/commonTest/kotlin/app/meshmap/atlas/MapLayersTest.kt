package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Drawing
import app.meshmap.geo.Pin
import app.meshmap.geo.TileSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MapLayersTest {

    private fun map(id: String, shown: Boolean = false) =
        MyMap(id, "$id.kmz", addedAt = 0, shown, Drawing(pins = listOf(Pin(Place(0.0, 0.0), id))), thumbnail = null, opacity = 0.5f)

    private val all = listOf(map("new", shown = true), map("middle"), map("old", shown = true))
    private val background = MutableStateFlow<TileSource?>(TileSource.Satellite)
    private val maps = MutableStateFlow(all)
    private val scope = CoroutineScope(Dispatchers.Default)
    private val choice = LayerChoice(background, maps, scope)

    private suspend fun await(condition: (MapLayers) -> Boolean) = choice.layers.first(condition)
    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(10_000) { body() } }

    @AfterTest
    fun stop() = scope.cancel()

    @Test
    fun starts_as_in_the_game() = test {
        assertEquals(MapLayers(TileSource.Satellite, all), await { it.maps.isNotEmpty() })
    }

    @Test
    fun older_maps_are_below_and_keep_their_opacity() {
        val layers = MapLayers(maps = all)
        assertEquals(listOf(all[2].drawing, all[0].drawing), layers.drawings)
        assertEquals(mapOf(all[2].drawing to 0.5f, all[0].drawing to 0.5f), layers.opacities)
        assertEquals(listOf(all[2].drawing), layers.without("new").drawings)
    }

    @Test
    fun choice_outlives_changes_in_the_game() = test {
        choice.setBackground(null)
        choice.show(all[0], false)
        choice.show(all[1], true)
        background.value = TileSource.Map
        // «new» и «middle» переключали, «old» удалили, «fresh» появилась сама.
        maps.value = listOf(map("fresh", shown = true), map("new", shown = true), map("middle"))
        val layers = await { it.background == null && it.maps.first().id == "fresh" }
        assertEquals(listOf("fresh" to true, "new" to false, "middle" to true), layers.maps.map { it.id to it.shown })

        choice.reset()
        assertEquals(MapLayers(TileSource.Map, maps.value), await { it.background != null })
    }
}
