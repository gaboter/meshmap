package app.meshmap.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.meshmap.design.Sign
import app.meshmap.engine.Marker
import app.meshmap.engine.Place
import app.meshmap.engine.Vitals
import app.meshmap.geo.Drawing
import app.meshmap.geo.Grid
import app.meshmap.geo.TileSource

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
    /** От середины знака до подписи, точек. У обведённого бойца подпись стоит за кругом. */
    internal fun labelGap(unit: MapUnit): Float = when {
        unit.place == selection -> RING_GAP
        // Кружок живого меньше знаков раненого и мёртвого.
        unit.isAlly -> NEAR_GAP
        else -> FAR_GAP
    }

    internal companion object {
        const val NEAR_GAP = 13f
        const val FAR_GAP = 18f

        /** Половина круга [MapImages.ring] и просвет в две точки. */
        const val RING_GAP = 32f
    }
}

@Immutable
public data class MapUnit(
    val id: Long,
    val sign: Sign,
    val place: Place,
    /** Градусы от севера. `null`: курс неизвестен, моя стрелка смотрит вверх экрана, а у остальных нет сектора. Знаки раненого и мёртвого не вращаются. */
    val heading: Double?,
    val label: MapLabel?,
    /** Цвет стрелки или кружка. У остальных знаков цвет свой, а моя стрелка без него того цвета, который выбрал игрок. */
    val color: Color = Color.Unspecified,
) {
    val isMe: Boolean get() = sign == Sign.Me || sign == Sign.MeLost
    internal val isAlly: Boolean get() = sign == Sign.Ally || sign == Sign.AllyOld

    /** Рисуется цветом [color], остальные знаки готовы заранее. */
    internal val isPainted: Boolean get() = isMe || isAlly

    /** На сколько повернуть знак. `null`: он всегда стоит ровно. */
    internal val turn: Double? get() = heading.takeIf { isPainted }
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

@Immutable
public data class MapTrail(val color: Color, val segments: List<List<Place>>)

/** На что нажали. */
public sealed interface MapTarget {
    public data class Unit(val id: Long) : MapTarget
    public data class Group(val members: List<Long>) : MapTarget
    public data class Marker(val id: String) : MapTarget
}
