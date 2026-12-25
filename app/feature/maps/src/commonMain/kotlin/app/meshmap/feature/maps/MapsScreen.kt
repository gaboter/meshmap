package app.meshmap.feature.maps

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.OfflineRegion
import app.meshmap.design.Caption
import app.meshmap.design.ListRow
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Space
import app.meshmap.design.formatSize
import app.meshmap.design.plural
import app.meshmap.geo.TileSource
import app.meshmap.map.BackgroundPicker

@Composable
public fun MapsScreen(
    background: TileSource?,
    maps: List<MyMap>,
    regions: List<OfflineRegion>,
    onBackground: (TileSource?) -> Unit,
    onMyMaps: () -> Unit,
    onOffline: () -> Unit,
    onBack: () -> Unit,
    /** На сервере есть карта, которой у нас нет. */
    newOnServer: Boolean = false,
) {
    Screen("Карта", onBack) {
        ScrollColumn {
            Caption("Фон")
            BackgroundPicker(background, onBackground, Modifier.padding(bottom = Space.m))
            ListRow("Мои карты", note = if (newOnServer) "Есть новая на сервере" else maps.shownTitle, onClick = onMyMaps)
            ListRow("Офлайн-карты", note = regions.summary, onClick = onOffline)
        }
    }
}

/** Имя показанной карты, а если их несколько, то сколько ещё. */
public val List<MyMap>.shownTitle: String?
    get() = filter { it.shown }.let { shown ->
        shown.firstOrNull()?.name?.let { if (shown.size > 1) "$it и ещё ${shown.size - 1}" else it }
    }

private val List<OfflineRegion>.summary: String?
    get() = if (isEmpty()) null else "${plural(size.toLong(), "карта", "карты", "карт")}, ${formatSize(sumOf { it.bytes })}"
