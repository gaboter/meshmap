package app.meshmap.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMap
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.VitalsIcon
import app.meshmap.design.isLandscape
import app.meshmap.design.mapShadow
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.map.FloatingButton
import app.meshmap.map.Follow
import app.meshmap.map.MapCamera
import app.meshmap.map.MapCredit
import app.meshmap.map.ZoomButtons
import app.meshmap.map.downloadNote
import app.meshmap.server.ServerStatus
import kotlinx.coroutines.flow.StateFlow

/** Кнопки по краям карты. Когда открыта шторка, от них остаётся только плашка: [sheetOpen]. */
@Composable
internal fun MapControls(
    state: GameState,
    server: StateFlow<ServerStatus?>,
    onRetryServer: () -> Unit,
    incoming: StateFlow<List<IncomingMap>>,
    onMyMaps: () -> Unit,
    message: String?,
    camera: MapCamera,
    gridSide: Int?,
    sheetOpen: Boolean,
    nearbyOpen: Boolean,
    onNearby: () -> Unit,
    onUnit: (Player) -> Unit,
    onVitals: () -> Unit,
    onSettings: () -> Unit,
    onScan: () -> Unit,
    onCreate: () -> Unit,
) {
    val landscape = isLandscape()
    val downloads = incoming.collectAsStateWithLifecycle().value.filter { it.downloadNote != null }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.m)) {
        if (!sheetOpen) {
            Buttons(state, camera, landscape, onVitals, onSettings)
            if (message != null) Message(message, landscape)
        }
        StatusPlate(state, server, onRetryServer, downloads, onMyMaps, gridSide, nearbyOpen, onNearby, onUnit, onScan, onCreate, landscape)
    }
}

@Composable
private fun BoxScope.Buttons(state: GameState, camera: MapCamera, landscape: Boolean, onVitals: () -> Unit, onSettings: () -> Unit) {
    val vitals = state.game?.takeUnless { it.solo }?.let { it.self?.vitals ?: Vitals.Alive }
    if (landscape) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(Size.wideButton),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            MainButtons(vitals, camera, onVitals, Modifier.fillMaxWidth().weight(1f))
        }
        SettingsButton(onSettings, Modifier.align(Alignment.BottomStart).size(Size.wideButton, Size.mainButton))
    } else {
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = Space.s).fillMaxWidth().height(Size.mainButton),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            MainButtons(vitals, camera, onVitals, Modifier.fillMaxHeight().weight(1f))
        }
        SettingsButton(onSettings, Modifier.align(Alignment.TopEnd).size(Size.touch))
    }
    // Под кнопками, у самого края экрана.
    MapCredit(state.settings.background, Modifier.align(Alignment.BottomCenter).offset(y = if (landscape) Space.m else Space.s))
    if (state.settings.showZoomButtons) ZoomButtons(camera)
}

@Composable
private fun MainButtons(vitals: Vitals?, camera: MapCamera, onVitals: () -> Unit, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    if (vitals != null) {
        FloatingButton("Моё состояние", onVitals, modifier) { VitalsIcon(vitals, Size.iconMain) }
    }
    FloatingButton("Где я", camera::nextFollow, modifier) {
        val glyph = if (camera.follow == Follow.Heading) Glyph.Heading else Glyph.Locate
        Icon(glyph, Size.iconMain, if (camera.follow == Follow.Off) colors.text else colors.accent)
    }
}

/** Сообщение, которое само исчезнет. Не закрывает ни главные кнопки, ни плашку. */
@Composable
private fun BoxScope.Message(text: String, landscape: Boolean) {
    val shape = RoundedCornerShape(Radius.control)
    val place = if (landscape) Modifier.align(Alignment.TopCenter) else Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp)
    Box(
        place.mapShadow(shape).clip(shape).background(MeshmapTheme.colors.raised).heightIn(min = 48.dp)
            .padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) { Label(text, style = MeshmapTheme.type.button, maxLines = 2, align = TextAlign.Center) }
}

@Composable
private fun SettingsButton(onClick: () -> Unit, modifier: Modifier) {
    FloatingButton("Настройки", onClick, modifier) { Icon(Glyph.Settings, Size.iconMain) }
}

