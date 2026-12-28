package app.meshmap.session

import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.Place
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Track
import app.meshmap.server.ServerStatus
import kotlinx.coroutines.flow.StateFlow

/** Единственная дверь из экранов к игре, связи и GPS. */
public interface GameSession {
    /** `null`, пока данные читаются с диска. */
    public val snapshot: StateFlow<Snapshot?>
    public val radio: StateFlow<RadioStatus>
    public val gps: StateFlow<GpsStatus>
    public val self: StateFlow<SelfPlace?>

    /**
     * Куда смотрит телефон, градусы от севера. `null`, пока неизвестно.
     * Меняется десятки раз в секунду, поэтому в [self] его нет: иначе с ним пересобирался бы весь экран.
     */
    public val heading: StateFlow<Double?>

    /** `null`: у отряда нет сервера. */
    public val server: StateFlow<ServerStatus?>

    /** Возвращает причину отказа или `null`, если всё получилось. */
    public suspend fun request(command: Event.Command): Refusal?

    public suspend fun track(id: Long): Track

    /** Рисунок чужой метки или `null`, если он ещё не пришёл. */
    public suspend fun picture(id: String): ByteArray?

    /** Что записано в коде или ссылке. `null`: это не наш код. Ничего не меняет. */
    public suspend fun readCode(code: String): CodeContent?

    /**
     * Подключает отряд к серверу из кода или ссылки. Компьютеру без отряда сначала передаёт наш отряд,
     * поэтому может занять несколько секунд.
     */
    public suspend fun connectServer(link: String): ServerRefusal?

    /** Не ждать следующей попытки соединиться с сервером. */
    public fun retryServer()

    /** Закрывает приложение вместе с Bluetooth, GPS и сервером. Отряд откроется снова при следующем запуске. */
    public fun turnOff()

    /** Компас нужен, только пока карта поворачивается за взглядом. */
    public fun setCompassEnabled(enabled: Boolean)

    /** Игрок вернулся в приложение и мог что-то включить или разрешить. */
    public fun refreshDevices()
}

/** Почему к серверу не подключиться. */
public enum class ServerRefusal {
    /** В коде или ссылке нет сервера. */
    NotAServer,

    /** У этого сервера другой отряд. */
    OtherSquad,

    /** Компьютер не отвечает, а отряд ему ещё надо передать. */
    NoAnswer,
}

/** Моё место прямо с телефона, без задержек сети. */
public data class SelfPlace(
    val place: Place,
    val accuracy: Double,
    /** Куда я иду, градусы от севера. Туда смотрит нос моей капли. `null`, пока я никуда не шёл. */
    val course: Double?,
    /** GPS сейчас работает. Иначе это последнее известное место. */
    val live: Boolean,
)

public enum class RadioStatus { Ready, Off, Denied, Unsupported }

public sealed interface GpsStatus {
    public data object Off : GpsStatus
    public data object Denied : GpsStatus
    public data class Searching(val satellites: Int) : GpsStatus
    public data class Found(val satellites: Int, val accuracy: Double) : GpsStatus
}
