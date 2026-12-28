package app.meshmap.feature.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.meshmap.design.Glyph
import app.meshmap.design.Label
import app.meshmap.design.Logo
import app.meshmap.design.MeIcon
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.Tile
import app.meshmap.design.WideButton
import app.meshmap.design.floating
import app.meshmap.design.isLandscape

/** Первый экран: войти в отряд, создать свой, вернуться в прошлый или открыть просто карту. */
@Composable
public fun EntryScreen(
    callsign: String,
    onCallsign: () -> Unit,
    onScan: () -> Unit,
    onCreate: () -> Unit,
    onSquads: () -> Unit,
    onSolo: () -> Unit,
) {
    val landscape = isLandscape()
    SceneryScreen(top = { if (!landscape) Callsign(callsign, onCallsign, Modifier.padding(start = Space.s, top = Space.m)) }) {
        if (landscape) Callsign(callsign, onCallsign, Modifier.align(Alignment.End).padding(bottom = Space.l))
        val height = if (landscape) Modifier.weight(1f) else Modifier.heightIn(min = Size.wideButton)
        WideButton("Сканировать код отряда", onScan, height, Glyph.Code, primary = true, large = true)
        Row(
            (if (landscape) Modifier.weight(1f) else Modifier.height(IntrinsicSize.Max)).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            val tile = Modifier.weight(1f).fillMaxHeight()
            Tile(Glyph.Plus, "Создать отряд", onCreate, tile, large = true)
            Tile(Glyph.History, "Мои отряды", onSquads, tile, large = true)
            Tile(Glyph.Map, "Только карта", onSolo, tile, large = true)
        }
    }
}

/** Отряд на карте и логотип, под ними или справа от них [content]. [bottom]: поле под ним в вертикальном виде. */
@Composable
internal fun SceneryScreen(bottom: Dp = 20.dp, top: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val landscape = isLandscape()
    Box(Modifier.fillMaxSize().background(MeshmapTheme.colors.window)) {
        SquadScenery(landscape)
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            top()
            if (landscape) {
                Logo(Modifier.align(Alignment.BottomStart).padding(start = Space.xl, end = ACTIONS + Space.xl, bottom = 14.dp))
                Column(
                    Modifier.align(Alignment.BottomEnd).padding(Space.m).width(ACTIONS).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.Bottom),
                    content = content,
                )
            } else {
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(start = Space.m, end = Space.m, bottom = bottom),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    Logo(Modifier.padding(bottom = Space.s))
                    content()
                }
            }
        }
    }
}

@Composable
private fun Callsign(callsign: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.floating().clickable(onClick = onClick).heightIn(min = Size.touch).padding(start = 10.dp, end = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MeIcon(MeshmapTheme.colors.self)
        Label(callsign, Modifier.weight(1f, fill = false), style = MeshmapTheme.type.title)
    }
}

/** Ширина столбца с кнопками в горизонтальном виде. */
private val ACTIONS = 336.dp
