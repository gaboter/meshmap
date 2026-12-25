package app.meshmap.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.meshmap.atlas.MyMap
import app.meshmap.design.Caption
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.Label
import app.meshmap.design.MapSheet
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.SheetHeader
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.control
import app.meshmap.design.formatDate
import app.meshmap.files.rememberPicture
import app.meshmap.geo.TileSource
import app.meshmap.map.resources.Res
import app.meshmap.map.resources.background_map
import app.meshmap.map.resources.background_map_day
import app.meshmap.map.resources.background_satellite
import org.jetbrains.compose.resources.painterResource

/**
 * Что видно на карте этого экрана: фон и свои карты. Показывать ли карту, говорит [MyMap.shown].
 * Длинный список тянут пальцем вверх. Ставить поверх карты, в коробку на весь экран.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
public fun LayersSheet(
    background: TileSource?,
    maps: List<MyMap>,
    onBackground: (TileSource?) -> Unit,
    onShow: (map: MyMap, on: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    MapSheet(onDismiss, header = { SheetHeader("Слои", onDismiss) }, rest = 0.7f) {
        Caption("Фон", Modifier.padding(top = Space.s))
        BackgroundPicker(background, onBackground)
        if (maps.isNotEmpty()) Caption("Мои карты", Modifier.padding(top = Space.m))
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            maps.forEach { map -> MapRow(map, onShow = { onShow(map, it) }) }
        }
    }
}

/** Карта, снимок или ничего. `null`: только сетка. */
@Composable
public fun BackgroundPicker(selected: TileSource?, onPick: (TileSource?) -> Unit, modifier: Modifier = Modifier) {
    val night = MeshmapTheme.colors.night
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s)) {
        val option = Modifier.weight(1f)
        BackgroundOption("Карта", selected == TileSource.Map, { onPick(TileSource.Map) }, option) {
            Image(
                painterResource(if (night) Res.drawable.background_map else Res.drawable.background_map_day),
                contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
        }
        BackgroundOption("Спутник", selected == TileSource.Satellite, { onPick(TileSource.Satellite) }, option) {
            Image(painterResource(Res.drawable.background_satellite), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        BackgroundOption("Нет", selected == null, { onPick(null) }, option) { EmptyGrid() }
    }
}

@Composable
private fun BackgroundOption(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, preview: @Composable () -> Unit) {
    val colors = MeshmapTheme.colors
    Column(
        modifier.control(onClick, if (selected) colors.active else colors.raised).semantics { this.selected = selected }
            .padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = Space.m),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(88.dp).clip(PictureShape).background(colors.outside)) { preview() }
        Label(text, style = MeshmapTheme.type.button, color = if (selected) colors.textOnActive else colors.text)
    }
}

@Composable
private fun EmptyGrid() {
    val color = MeshmapTheme.colors.contour
    Canvas(Modifier.fillMaxSize()) {
        val step = 22.dp.toPx()
        generateSequence(9.dp.toPx()) { it + step }.takeWhile { it < size.width }
            .forEach { drawLine(color, Offset(it, 0f), Offset(it, size.height), 1.dp.toPx()) }
        generateSequence(11.dp.toPx()) { it + step }.takeWhile { it < size.height }
            .forEach { drawLine(color, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }
    }
}

/** Своя карта в списке. Глаз справа показывает и прячет её. */
@Composable
public fun MapRow(map: MyMap, onShow: (Boolean) -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit = { onShow(!map.shown) }) {
    val colors = MeshmapTheme.colors
    Row(
        modifier.fillMaxWidth().control(onClick).padding(Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MapThumbnail(map.thumbnail, Glyph.Layers, Modifier.alpha(if (map.shown) 1f else 0.5f))
        Column(Modifier.weight(1f)) {
            Label(map.name, style = MeshmapTheme.type.strong, color = if (map.shown) colors.text else colors.textSecondary, maxLines = 2)
            Label(formatDate(map.addedAt), style = MeshmapTheme.type.caption, color = colors.textSecondary)
        }
        val (glyph, action) = if (map.shown) Glyph.Eye to "Скрыть" else Glyph.EyeOff to "Показать"
        IconButton(glyph, "$action ${map.name}", { onShow(!map.shown) }, primary = map.shown, color = colors.panel)
    }
}

/** Картинка карты в списке. Пока её нет, на её месте [instead]. */
@Composable
public fun MapThumbnail(path: String?, instead: Glyph, modifier: Modifier = Modifier) {
    val picture = rememberPicture(path, maxSide = 256)
    Box(
        modifier.size(Size.thumbnail).clip(PictureShape).background(MeshmapTheme.colors.pressed),
        contentAlignment = Alignment.Center,
    ) {
        if (picture == null) Icon(instead) else Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

private val PictureShape = RoundedCornerShape(4.dp)
