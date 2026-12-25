package app.meshmap.atlas

import androidx.compose.runtime.Immutable
import app.meshmap.engine.Place
import app.meshmap.files.PickedFile
import app.meshmap.geo.Drawing
import kotlinx.coroutines.flow.StateFlow

/** Карта, которую добавил игрок. */
@Immutable
public data class MyMap(
    val id: String,
    val name: String,
    val addedAt: Long,
    val shown: Boolean,
    /** Что рисовать: уже там, куда карту передвинул игрок. */
    val drawing: Drawing,
    /** Картинка для списка. */
    val thumbnail: String?,
    /** То же самое, но на месте из файла. */
    val original: Drawing = drawing,
    /** `null`: карта лежит ровно так, как записано в файле. */
    val move: MapMove? = null,
    /** Видимость от 0 до 1. */
    val opacity: Float = 1f,
    /** SHA-256 исходного файла: по нему узнаём ту же карту у других. `null`, пока не посчитан. */
    val fingerprint: String? = null,
) {
    /** Готовые плитки привязаны к общей сетке, подвинуть или повернуть их нельзя. */
    val canMove: Boolean get() = original.tiles == null
}

/** Что сейчас с добавлением карты. */
public sealed interface Adding {
    public val name: String

    /** [progress] от 0 до 1. */
    public data class Working(override val name: String, val progress: Float) : Adding
    public data class Failed(override val name: String, val reason: AddingFailure) : Adding
}

public enum class AddingFailure {
    UnknownFormat,

    /** Файл открылся, но рисовать в нём нечего. */
    Empty,
    Broken,
    NoSpace,
}

/** Картинка, которую игрок сейчас ставит на место. */
@Immutable
public data class Draft(val file: String, val name: String, val width: Int, val height: Int)

/** Свои карты. Лежат на телефоне и сами никуда не отправляются. */
public interface MyMaps {
    /** Новые сверху. */
    public val maps: StateFlow<List<MyMap>>
    public val adding: StateFlow<Adding?>
    public val draft: StateFlow<Draft?>

    /** Возвращает добавленную карту или `null`, причина тогда в [adding]. */
    public suspend fun add(file: PickedFile): MyMap?

    public fun cancelAdding()

    /** `false`, если картинка не открылась. */
    public suspend fun startDraft(file: PickedFile): Boolean

    /** Сохраняет поставленную картинку как KMZ. Углы по часовой стрелке от левого верхнего. */
    public suspend fun saveDraft(name: String, corners: List<Place>): MyMap?

    public fun show(id: String, on: Boolean)

    /** Передвигает карту относительно места из файла, `null` возвращает её туда. Сам файл не меняется. */
    public fun move(id: String, to: MapMove?)

    /** [opacity] от 0 до 1. */
    public fun setOpacity(id: String, opacity: Float)

    public fun delete(id: String)

    /** Файл, которым можно поделиться. Сдвиг и видимость в него не попадают: это настройки на своём телефоне. */
    public fun sourceOf(id: String): String?
}
