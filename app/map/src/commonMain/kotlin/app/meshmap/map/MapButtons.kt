package app.meshmap.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.meshmap.design.BackButton
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Space
import app.meshmap.design.isLandscape
import app.meshmap.design.floating
import app.meshmap.design.mapShadow
import app.meshmap.geo.TileSource

/** Кнопка поверх карты. [active]: выбрана. */
@Composable
public fun FloatingButton(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = MeshmapTheme.colors
    Box(
        modifier.floating(color = if (active) colors.active else colors.float).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name; selected = active },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Квадратная кнопка экрана, который целиком занят картой, например «Слои». */
@Composable
public fun MapIconButton(glyph: Glyph, name: String, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false) {
    IconButton(glyph, name, onClick, modifier.mapShadow(RoundedCornerShape(Radius.control)), primary = active)
}

@Composable
public fun MapBackButton(onBack: () -> Unit, beforeLeaving: () -> Unit = {}): Unit =
    BackButton(onBack, Modifier.mapShadow(RoundedCornerShape(Radius.control)), beforeLeaving)

/** Некрупная круглая кнопка поверх карты. */
@Composable
public fun RoundButton(name: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.size(48.dp).mapShadow(CircleShape).clip(CircleShape).background(MeshmapTheme.colors.raised).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** «+» и «−»: справа посередине, в горизонтальном виде снизу по центру. */
@Composable
public fun BoxScope.ZoomButtons(camera: MapCamera, modifier: Modifier = Modifier) {
    val zoomIn = @Composable { RoundButton("Ближе", camera::zoomIn) { Icon(Glyph.Plus) } }
    val zoomOut = @Composable { RoundButton("Дальше", camera::zoomOut) { Icon(Glyph.Minus) } }
    if (isLandscape()) {
        Row(modifier.align(Alignment.BottomCenter), Arrangement.spacedBy(Space.m)) {
            zoomOut()
            zoomIn()
        }
    } else {
        Column(modifier.align(Alignment.CenterEnd), Arrangement.spacedBy(Space.m)) {
            zoomIn()
            zoomOut()
        }
    }
}

/** Откуда карта. Этого требуют её авторы. */
@Composable
public fun MapCredit(background: TileSource?, modifier: Modifier = Modifier) {
    val text = when (background) {
        TileSource.Map -> "© OpenStreetMap"
        TileSource.Satellite -> "© VersaTiles sources"
        null -> return
    }
    val shadow = Shadow(MeshmapTheme.colors.outline, blurRadius = 4f)
    Label(text, modifier, MeshmapTheme.type.body.copy(fontSize = 10.sp, lineHeight = 12.sp, shadow = shadow), MeshmapTheme.colors.textSecondary)
}
