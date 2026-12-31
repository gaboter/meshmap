package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.meshmap.design.resources.*
import app.meshmap.engine.LinkState
import app.meshmap.engine.Marker
import app.meshmap.engine.MarkerKind
import app.meshmap.engine.Vitals
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.geometry.Size as PixelSize
import kotlin.math.max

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
    Tent(Res.drawable.ic_tent),
    Cross(Res.drawable.ic_wounded),
    Mug(Res.drawable.ic_mug),
    Drop(Res.drawable.ic_drop),
    Clock(Res.drawable.ic_clock),
    Flag(Res.drawable.ic_flag),
    Shield(Res.drawable.ic_shield),
    Bolt(Res.drawable.ic_bolt),
    Key(Res.drawable.ic_key),
    Battery(Res.drawable.ic_battery),
    Skull(Res.drawable.ic_dead),
}

/** Цветные знаки: их цвет несёт смысл. От темы меняется только оттенок. Бойцов рисуют [MePainter] и [AllyPainter], состояния [VitalsIcon]. */
public enum class Sign(internal val resource: DrawableResource) {
    LinkGood(Res.drawable.ic_link_good),
    LinkWeak(Res.drawable.ic_link_weak),

    /** Прямой связи нет, новости приносят другие. */
    LinkRelay(Res.drawable.ic_link_relay),
    LinkNone(Res.drawable.ic_link_none),
    LinkOff(Res.drawable.ic_link_off),

    GpsGood(Res.drawable.ic_gps_good),
    GpsWeak(Res.drawable.ic_gps_weak),
    GpsNone(Res.drawable.ic_gps_none),
    GpsOff(Res.drawable.ic_gps_off),

    /** Красный конец показывает на север. */
    North(Res.drawable.ic_north),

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

/**
 * Рисунки состояний. Между телефонами ходит номер, поэтому порядок менять нельзя, а новые добавляются в конец.
 * [share]: какую часть кружка занимает рисунок. Крест и череп нарисованы с полями, поэтому у них весь.
 */
public enum class VitalsSign(public val glyph: Glyph, internal val share: Float = 0.6f) {
    Home(Glyph.Home),
    Tent(Glyph.Tent),
    Cross(Glyph.Cross, share = 1f),
    Mug(Glyph.Mug),
    Drop(Glyph.Drop),
    Clock(Glyph.Clock),
    Pause(Glyph.Pause),
    Flag(Glyph.Flag),
    Shield(Glyph.Shield),
    Bolt(Glyph.Bolt),
    Key(Glyph.Key),
    Pulse(Glyph.Status, share = ON_MAP),
    Battery(Glyph.Battery),
    People(Glyph.People),
    Skull(Glyph.Skull, share = 1f),
    ;

    public companion object {
        public fun of(vitals: Vitals): VitalsSign = entries.getOrElse(vitals.sign) { Pulse }
    }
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

/** Кружок цвета состояния с рисунком. [size]: сам кружок. */
@Composable
public fun VitalsIcon(vitals: Vitals, size: Dp = VitalsIconSize, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    val color = colors.of(vitals.paint)
    val sign = VitalsSign.of(vitals)
    Box(modifier.size(size).background(color, CircleShape), Alignment.Center) { Icon(sign.glyph, size * sign.share, colors.inkOn(color)) }
}

/** Одного роста с кружком бойца в списках и на карте. */
public val VitalsIconSize: Dp = 24.dp

/** То же для карты. Кружок там мелкий, поэтому рисунок занимает в нём больше места. [glyphs]: рисунки, готовые к рисованию. */
public fun DrawScope.drawVitals(vitals: Vitals, colors: Palette, glyphs: Map<VitalsSign, Painter>) {
    val color = colors.of(vitals.paint)
    val sign = VitalsSign.of(vitals)
    val side = size.minDimension * max(sign.share, ON_MAP)
    drawCircle(color, radius = size.minDimension / 2)
    translate((size.width - side) / 2, (size.height - side) / 2) {
        with(glyphs.getValue(sign)) { draw(PixelSize(side, side), colorFilter = ColorFilter.tint(colors.inkOn(color))) }
    }
}

private const val ON_MAP = 2 / 3f
