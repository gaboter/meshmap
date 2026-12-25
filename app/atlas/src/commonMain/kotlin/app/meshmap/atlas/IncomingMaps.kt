package app.meshmap.atlas

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Карта, которой на телефоне ещё нет. */
@Immutable
public data class IncomingMap(
    /** Отпечаток, он же [MyMap.fingerprint]. */
    val id: String,
    val name: String,
    val bytes: Long,
    /** Есть на сервере отряда. Иначе её предлагает боец по Bluetooth. */
    val onServer: Boolean,
    val state: IncomingState = IncomingState.Offered,
)

public sealed interface IncomingState {
    /** Можно скачать. */
    public data object Offered : IncomingState

    /** Ждёт, пока докачается другая. */
    public data object Queued : IncomingState

    /** Ждёт связи с сервером. */
    public data object NoLink : IncomingState

    /** [progress] от 0 до 1, [speed] в байтах в секунду. `null`, пока её не измерили. */
    public data class Loading(val progress: Float, val speed: Long? = null) : IncomingState

    /** Не вышло. Скачанное не пропало, можно продолжить. */
    public data object Failed : IncomingState
    public data object NoSpace : IncomingState
}

/** Боец прислал карту: спросить игрока, нужна ли она. */
@Immutable
public data class MapQuestion(
    val id: String,
    val name: String,
    val bytes: Long,
    /** Позывной. `null`, если ещё не пришёл. */
    val author: String?,
    /** Скачается с сервера, а не по Bluetooth. */
    val fromServer: Boolean,
)

/** Чем кончилось «Поделиться с отрядом». */
public enum class Sharing { Sent, NoBluetooth, NobodyNear, TooBig, Unreadable }

/** Карты с сервера и от бойцов. Сами не качаются, решает игрок. */
public interface IncomingMaps {
    /** Каждая карта один раз, даже если её предлагают и сервер, и боец. */
    public val maps: StateFlow<List<IncomingMap>>
    public val question: StateFlow<MapQuestion?>

    /** Скачать или продолжить. */
    public fun download(id: String)
    public fun cancel(id: String)

    /** Отклонить карту от бойца, больше о ней не спросят. */
    public fun decline(id: String)

    /** Спрятать вопрос, не отвечая: карта остаётся в списке. */
    public fun postpone(id: String)

    /** Один раз предлагает карту всем, кто на связи по Bluetooth. */
    public suspend fun share(map: MyMap): Sharing

    /** Ничего не приходит. Для тестов и просмотра экранов. */
    public object None : IncomingMaps {
        override val maps: StateFlow<List<IncomingMap>> = MutableStateFlow(emptyList())
        override val question: StateFlow<MapQuestion?> = MutableStateFlow(null)
        override fun download(id: String): Unit = Unit
        override fun cancel(id: String): Unit = Unit
        override fun decline(id: String): Unit = Unit
        override fun postpone(id: String): Unit = Unit
        override suspend fun share(map: MyMap): Sharing = Sharing.NobodyNear
    }
}
