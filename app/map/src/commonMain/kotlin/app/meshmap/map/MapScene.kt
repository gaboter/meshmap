package app.meshmap.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.meshmap.design.Sign
import app.meshmap.engine.Marker
import app.meshmap.engine.Paint
import app.meshmap.engine.Place
import app.meshmap.engine.Vitals
import app.meshmap.geo.Drawing
import app.meshmap.geo.Grid
import app.meshmap.geo.TileSource
import kotlin.math.PI
import kotlin.math.cos

/** Что нарисовать поверх карты. */
@Immutable
public data class MapScene(
    /** `null`: фон выключен, под сценой только сетка. */
    val background: TileSource? = TileSource.Map,
    /** Сетка там, где карты нет. */
    val grid: Grid? = null,
    /** Свои карты, нижние первыми. */
    val drawings: List<Drawing> = emptyList(),
    /** Видимость своих карт от 0 до 1. Кого здесь нет, видны полностью. */
    val opacities: Map<Drawing, Float> = emptyMap(),
    val units: List<MapUnit> = emptyList(),
    val groups: List<MapGroup> = emptyList(),
    val markers: List<MapMarker> = emptyList(),
    val trails: List<MapTrail> = emptyList(),
    /** Место, обведённое кругом. */
    val selection: Place? = null,
) {
    /** От середины знака до подписи, точек. У обведённого бойца подпись стоит за кругом. [bearing]: куда смотрит верх экрана. */
    internal fun labelGap(unit: MapUnit, side: LabelSide, bearing: Double): Float = when {
        unit.place == selection -> RING_GAP
        unit.heading != null && cos((unit.heading - bearing - side.angle) * PI / 180) > NOSE_NEAR -> NOSE_GAP
        else -> GAP
    }

    internal companion object {
        const val GAP = 15f

        /** Нос капли смотрит на подпись. */
        const val NOSE_GAP = 21f

        /** Косинус угла между носом и подписью, при котором нос до неё достаёт. */
        const val NOSE_NEAR = 0.6

        /** Половина круга [MapImages.ring] и просвет в две точки. */
        const val RING_GAP = 32f
    }
}

@Immutable
public data class MapUnit(
    val id: Long,
    val place: Place,
    /** Градусы от севера, туда смотрит нос капли. `null`: курс неизвестен, носа нет. */
    val heading: Double?,
    val label: MapLabel? = null,
    /** Цвет, который выбрал боец. `null`: мой цвет из темы. */
    val paint: Paint? = null,
    val vitals: Vitals = Vitals.Alive,
    /** Место могло измениться: капля пустая. */
    val old: Boolean = false,
    val isMe: Boolean = false,
) {
    /** Состояние, знак которого лежит поверх капли. Он всегда стоит ровно, как бы ни повернулись капля и карта. Моё показывает рамка. */
    internal val badge: Vitals? get() = vitals.takeUnless { isMe || it.isAlive }
}

@Immutable
public data class MapLabel(val text: String, val color: Color)

/** Бойцы, которые издали сливаются в одну точку. */
@Immutable
public data class MapGroup(val members: List<Long>, val place: Place, /** Кому хуже всех. */ val worst: Vitals)

@Immutable
public data class MapMarker(val id: String, val icon: MarkerIcon, val place: Place)

/** Знак метки: из общего набора или свой рисунок. */
@Immutable
public sealed interface MarkerIcon {
    public data class Common(val sign: Sign) : MarkerIcon

    /** [picture] `null`, пока рисунок не пришёл по сети. */
    public data class Own(val name: String, val picture: ImageBitmap?) : MarkerIcon
}

/** Толщина следа в точках экрана, одна на любом масштабе. */
internal const val TRAIL_WIDTH = 4f

@Immutable
public data class MapTrail(val color: Color, val segments: List<List<Place>>)

/** На что нажали. */
public sealed interface MapTarget {
    public data class Unit(val id: Long) : MapTarget
    public data class Group(val members: List<Long>) : MapTarget
    public data class Marker(val id: String) : MapTarget
}
