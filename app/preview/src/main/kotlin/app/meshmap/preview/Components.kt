package app.meshmap.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.meshmap.design.ButtonRowPadding
import app.meshmap.design.ColorSheet
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.RecordButton
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Sign
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.SwitchRow
import app.meshmap.design.Tile
import app.meshmap.design.UnitColor
import app.meshmap.design.VitalsIcon
import app.meshmap.design.VitalsSign
import app.meshmap.design.WideButton
import app.meshmap.design.mapShadow
import app.meshmap.engine.Vitals
import app.meshmap.geo.TileSource
import app.meshmap.map.Follow
import app.meshmap.map.LayersSheet
import app.meshmap.map.MapCamera
import app.meshmap.map.MapLabel
import app.meshmap.map.MapRow
import app.meshmap.map.MapScene
import app.meshmap.map.MapSurface
import app.meshmap.map.MapUnit

/** Общие части интерфейса, которых на готовых экранах ещё нет. */
internal fun componentShots(): List<Shot> {
    val maps = FakeMaps().maps.value
    val many = List(4) { round -> maps.map { it.copy(id = "$round/${it.id}") } }.flatten()
    return listOf(
        Shot("parts") { Parts() },
        Shot("signs") { Signs() },
        Shot("swipe") {
            Screen("Мои карты", {}) {
                val swiped = remember { SwipedRow(maps[1].id) }
                maps.forEach { map -> SwipeRow(map.id, swiped, {}) { MapRow(map, {}) } }
            }
        },
        Shot("layers") { Box(Modifier.fillMaxSize().background(MeshmapTheme.colors.outside)) { LayersSheet(TileSource.Map, maps, {}, { _, _ -> }, {}) } },
        Shot("layers-many") { Box(Modifier.fillMaxSize().background(MeshmapTheme.colors.outside)) { LayersSheet(null, many, {}, { _, _ -> }, {}) } },
        Shot("my-color") { Screen("Отряд", {}) { ColorSheet(UnitColor.Azure.paint, {}, {}, {}) } },
        Shot("danger") { Screen("Треки", {}) { Dialog("Удалить запись?", "25 декабря, 12:40", "Удалить", {}, {}, danger = true, glyph = Glyph.Trash) } },
        Shot("heading") { Headings() },
    )
}

@Composable
private fun Parts() = Screen("Части", {}) {
    ScrollColumn {
        ListRow("Трек пишется", note = "2 ч 14 мин, 5,8 км", padding = ButtonRowPadding, trailing = { RecordButton(true, {}) })
        ListRow("Записать трек", padding = ButtonRowPadding, trailing = { RecordButton(false, {}) })
        SwitchRow("Включено", true, {})
        SwitchRow("Выключено", false, {})
        ListRow("Выйти из отряда", danger = true, onClick = {})
        WideButton("Удалить", {}, glyph = Glyph.Trash, danger = true)
        WideButton("Главная", {}, glyph = Glyph.Done, primary = true)
        WideButton("Крупная", {}, glyph = Glyph.Code, primary = true, large = true)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Tile(Glyph.Share, "Поделиться", {}, Modifier.weight(1f))
            Tile(Glyph.Trash, "Удалить", {}, Modifier.weight(1f), danger = true)
            IconButton(Glyph.Layers, "Слои", {}, Modifier.mapShadow(RoundedCornerShape(Radius.control)))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Signs() = Screen("Знаки", {}) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xl)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.m)) { Glyph.entries.forEach { Icon(it) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.m)) { Sign.entries.forEach { Icon(it) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            VitalsSign.entries.forEach { sign -> VitalsIcon(Vitals(0, "", sign.ordinal, UnitColor.entries[sign.ordinal % UnitColor.entries.size].paint), 40.dp) }
        }
    }
}

/** Все состояния, свежие и старые данные. Слева я и боец с курсом, справа без него. */
@Composable
private fun Headings() {
    val states = listOf(false, true).flatMap { old -> (standard + rest).map { it to old } }
    val kinds = listOf(30.0, null).flatMap { heading -> listOf(true, false).map { it to heading } }
    val units = states.flatMapIndexed { row, (vitals, old) ->
        kinds.mapIndexed { column, (isMe, heading) ->
            val label = MapLabel("Лис", MeshmapTheme.colors.text).takeUnless { isMe }
            MapUnit(row * 4L + column, at(275 - row * 45, column * 70 - 90), heading, label, UnitColor.Pink.paint, vitals, old, isMe)
        }
    }
    MapSurface(MapScene(units = units), remember { MapCamera(Follow.Off) }, null, {}, { _, _ -> }, Modifier.fillMaxSize())
}
