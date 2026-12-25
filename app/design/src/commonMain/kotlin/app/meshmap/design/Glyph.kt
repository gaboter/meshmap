package app.meshmap.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import app.meshmap.design.resources.*
import app.meshmap.engine.LinkState
import app.meshmap.engine.Marker
import app.meshmap.engine.MarkerKind
import app.meshmap.engine.Vitals
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Одноцветные иконки. Цвет задаёт место, где иконка стоит. */
public enum class Glyph(internal val resource: DrawableResource) {
    Status(Res.drawable.ic_status),
    Marker(Res.drawable.ic_marker),
    Locate(Res.drawable.ic_locate),
    Heading(Res.drawable.ic_heading),
    Close(Res.drawable.ic_close),
    Trail(Res.drawable.ic_trail),
    Plus(Res.drawable.ic_plus),
    Minus(Res.drawable.ic_minus),
    Settings(Res.drawable.ic_settings),
    Back(Res.drawable.ic_back),
    Forward(Res.drawable.ic_forward),
    Code(Res.drawable.ic_code),
    Trash(Res.drawable.ic_trash),
    Done(Res.drawable.ic_done),
    People(Res.drawable.ic_people),
    Map(Res.drawable.ic_map),
    History(Res.drawable.ic_history),
    Captain(Res.drawable.ic_captain),
    Bluetooth(Res.drawable.ic_bluetooth),
    Gps(Res.drawable.ic_gps),
    Layers(Res.drawable.ic_layers),
    Picture(Res.drawable.ic_image),
    Wheel(Res.drawable.ic_wheel),
    Refresh(Res.drawable.ic_refresh),
    Rotate(Res.drawable.ic_rotate),
    Share(Res.drawable.ic_share),
    Search(Res.drawable.ic_search),
    Download(Res.drawable.ic_download),
    Eye(Res.drawable.ic_eye),
    EyeOff(Res.drawable.ic_eye_off),
    Play(Res.drawable.ic_play),
    Pause(Res.drawable.ic_pause),
    GridSide(Res.drawable.ic_grid_side),
    Record(Res.drawable.ic_record),
    Stop(Res.drawable.ic_stop),
    Server(Res.drawable.ic_server),
    Link(Res.drawable.ic_link),
    Move(Res.drawable.ic_move),
    Undo(Res.drawable.ic_undo),
    Letters(Res.drawable.ic_letters),
    Home(Res.drawable.ic_home),
    Power(Res.drawable.ic_power),
    Help(Res.drawable.ic_help),
    NoInternet(Res.drawable.ic_no_internet),
}

/** Цветные знаки: их цвет несёт смысл. От темы меняется только оттенок, а цвета бойцов у обеих тем одни. */
public enum class Sign(/** `null`: рисует [ArrowPainter] или [AllyPainter]. */ internal val resource: DrawableResource?) {
    Me(null),
    MeLost(null),
    Ally(null),
    AllyOld(null),
    Wounded(Res.drawable.ic_unit_wounded),
    Dead(Res.drawable.ic_unit_dead),

    LinkGood(Res.drawable.ic_link_good),
    LinkWeak(Res.drawable.ic_link_weak),
    LinkNone(Res.drawable.ic_link_none),
    LinkOff(Res.drawable.ic_link_off),

    GpsGood(Res.drawable.ic_gps_good),
    GpsWeak(Res.drawable.ic_gps_weak),
    GpsNone(Res.drawable.ic_gps_none),
    GpsOff(Res.drawable.ic_gps_off),

    Infantry(Res.drawable.ic_marker_infantry),
    Vehicle(Res.drawable.ic_marker_vehicle),
    Mortar(Res.drawable.ic_marker_mortar),
    Sniper(Res.drawable.ic_marker_sniper),
    Danger(Res.drawable.ic_marker_danger),
    Rally(Res.drawable.ic_marker_rally),
    Medic(Res.drawable.ic_marker_medic),
    Ammo(Res.drawable.ic_marker_ammo),
    ;

    public companion object {
        public fun of(kind: MarkerKind): Sign = when (kind) {
            MarkerKind.Infantry -> Infantry
            MarkerKind.Vehicle -> Vehicle
            MarkerKind.Mortar -> Mortar
            MarkerKind.Sniper -> Sniper
            MarkerKind.Danger -> Danger
            MarkerKind.Rally -> Rally
            MarkerKind.Medic -> Medic
            MarkerKind.Ammo -> Ammo
        }

        public fun of(link: LinkState): Sign = when (link) {
            LinkState.Good -> LinkGood
            LinkState.Weak -> LinkWeak
        }
    }
}

public val MarkerKind.title: String
    get() = when (this) {
        MarkerKind.Infantry -> "Пехота"
        MarkerKind.Vehicle -> "Техника"
        MarkerKind.Mortar -> "Миномёт"
        MarkerKind.Sniper -> "Снайпер"
        MarkerKind.Danger -> "Опасность"
        MarkerKind.Rally -> "Сбор"
        MarkerKind.Medic -> "Медик"
        MarkerKind.Ammo -> "Боеприпасы"
    }

public val Vitals.title: String
    get() = when (this) {
        Vitals.Alive -> "Жив"
        Vitals.Wounded -> "Ранен"
        Vitals.Dead -> "Мёртв"
    }

@Composable
public fun rememberGlyphPainter(glyph: Glyph): Painter = painterResource(glyph.resource)

@Composable
public fun Icon(glyph: Glyph, size: Dp = Size.icon, color: Color = MeshmapTheme.colors.text, modifier: Modifier = Modifier) {
    Image(painterResource(glyph.resource), contentDescription = null, modifier.size(size), colorFilter = ColorFilter.tint(color))
}

@Composable
public fun Icon(sign: Sign, size: Dp = Size.iconLarge, modifier: Modifier = Modifier) {
    Image(rememberSignPainter(sign), contentDescription = null, modifier.size(size))
}

/**
 * Живой обозначается пульсом, раненый и мёртвый теми же знаками, что на карте.
 * У крупного знака [size] это сам кружок: обводка выходит за край, поэтому обрезать это место нельзя.
 */
@Composable
public fun VitalsIcon(vitals: Vitals, size: Dp = Size.iconLarge, onActive: Boolean = false, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    when (vitals) {
        Vitals.Alive -> Pulse(size, if (onActive) colors.ownOnActive else colors.good, modifier)
        Vitals.Wounded, Vitals.Dead -> {
            val sign = if (vitals == Vitals.Wounded) Sign.Wounded else Sign.Dead
            val drawn = if (size > Size.iconLarge) size * 4 / 3 else size
            Box(modifier.size(size), Alignment.Center) { Icon(sign, drawn, Modifier.requiredSize(drawn)) }
        }
    }
}

/** Линия пульса пробегает слева направо поверх бледной. */
@Composable
private fun Pulse(size: Dp, color: Color, modifier: Modifier) {
    val progress = rememberInfiniteTransition().animateFloat(
        initialValue = 0f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1_600, easing = LinearEasing)),
    )
    Box(modifier) {
        Icon(Glyph.Status, size, color, Modifier.alpha(0.25f))
        Icon(
            Glyph.Status, size, color,
            Modifier.drawWithContent {
                // Состояние читается только при рисовании, поэтому экран не пересобирается на каждый кадр.
                clipRect(right = this.size.width * progress.value) { this@drawWithContent.drawContent() }
            },
        )
    }
}
