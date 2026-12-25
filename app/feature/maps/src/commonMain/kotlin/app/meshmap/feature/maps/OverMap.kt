package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.meshmap.design.Glyph
import app.meshmap.design.Radius
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.design.mapShadow
import app.meshmap.geo.TileSource
import app.meshmap.map.MapCredit

/** Высота главной кнопки, когда надпись в одну строку. */
internal val BUTTON_HEIGHT = 76.dp

/** Место для кнопок поверх карты: внутри выреза и системных полос, над клавиатурой. */
@Composable
internal fun OverMap(content: @Composable BoxScope.() -> Unit): Unit =
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(Space.m), content = content)

/** Главное действие экрана: внизу во всю ширину, в горизонтальном виде в правом углу. */
@Composable
internal fun BoxScope.MainButton(text: String, onClick: () -> Unit, glyph: Glyph?, enabled: Boolean = true) {
    val shadow = if (enabled) Modifier.mapShadow(RoundedCornerShape(Radius.control)) else Modifier
    val place = if (isLandscape()) Modifier.align(Alignment.BottomEnd).width(Size.column) else bottom()
    WideButton(text, onClick, place.then(shadow), glyph, primary = true, enabled = enabled)
}

/** Низ вертикального экрана. Под кнопкой остаётся место для [CreditBelow]. */
internal fun BoxScope.bottom(): Modifier = Modifier.align(Alignment.BottomCenter).padding(start = Space.xs, end = Space.xs, bottom = Space.s)

/** Откуда карта: у самого края экрана, под кнопками. */
@Composable
internal fun BoxScope.CreditBelow(background: TileSource?): Unit =
    MapCredit(background, Modifier.align(Alignment.BottomCenter).offset(y = if (isLandscape()) Space.m else Space.s))
