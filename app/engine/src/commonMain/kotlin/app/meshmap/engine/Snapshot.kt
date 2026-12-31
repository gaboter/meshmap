package app.meshmap.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Всё, что ядро знает для экрана. Время в миллисекундах Unix. */
@Serializable
public data class Snapshot(
    val callsign: String? = null,
    /** Мои кнопки состояния по порядку. */
    val buttons: List<Vitals> = emptyList(),
    /** Убранные «Жив», «Ранен» и «Мёртв»: их можно вернуть. */
    val removedButtons: List<Vitals> = emptyList(),
    val game: Game? = null,
    val games: List<GameCard> = emptyList(),
    val recording: Recording = Recording(),
    /** Готовые треки, новые сверху. */
    val tracks: List<TrackCard> = emptyList(),
)

/** Запись моего трека. */
@Serializable
public data class Recording(
    val on: Boolean = false,
    /** Записать не вышло: на телефоне нет места. */
    val failed: Boolean = false,
    /** `null`, пока нет ни одной точки. */
    val startedAt: Long? = null,
    val meters: Double = 0.0,
)

@Serializable
public data class TrackCard(
    val id: Long,
    val game: Long? = null,
    val startedAt: Long,
    val endedAt: Long,
    val meters: Double,
)

/** Записанный путь. */
@Serializable
public data class Track(
    /** Как выглядят состояния, которые встречаются в [points]. */
    val looks: List<Vitals>,
    val points: List<TrackPoint>,
)

/** [vitals]: номер состояния. */
@Serializable
public data class TrackPoint(val at: Long, val place: Place, val vitals: Int)

/** Что происходит со связью прямо сейчас. */
@Serializable
public data class Links(val links: List<Link>, val records: Int, val epoch: Int)

@Serializable
public data class Link(
    val peer: Long? = null,
    val callsign: String? = null,
    val outgoing: Boolean,
    /** Соединение с сервером, а не Bluetooth. */
    val server: Boolean = false,
    /** Код отряда у соседа такой же. */
    val inStep: Boolean,
    val rssi: Int? = null,
    val ageMs: Long,
    val sentBytes: Long,
    val receivedBytes: Long,
)

@Serializable
public data class GameCard(
    val id: Long,
    val name: String,
    val openedAt: Long,
    val endsAt: Long,
    val canResume: Boolean,
)

@Serializable
public data class Game(
    val id: Long,
    val name: String,
    /** Карта без отряда. */
    val solo: Boolean,
    /** То, что показывает QR. */
    val code: String,
    /** То же ссылкой, если у отряда есть сервер. */
    val link: String? = null,
    val server: Server? = null,
    val me: Long,
    val captain: Long? = null,
    val pace: SquadPace = SquadPace(),
    /** Код отряда сменился, а мне новый не прислали. */
    val lockedOut: Boolean = false,
    /** Следы включены сразу у всех остальных. */
    val trailsOn: Boolean = false,
    val myTrailOn: Boolean = false,
    /** Все участники, включая компьютер отряда. */
    val players: List<Player>,
    val markers: List<Marker>,
    /** Карты, которые предлагают другие. */
    val offers: List<MapOffer> = emptyList(),
) {
    val self: Player? get() = players.find { it.id == me }
    val isCaptain: Boolean get() = captain == me
    val people: List<Player> get() = players.filter { !it.server }
    val others: List<Player> get() = people.filter { it.id != me }
}

/** Когда телефон бойца шлёт его место. */
@Serializable
public data class Pace(
    /** Раз в столько секунд, если расчёт верен. */
    val everySecs: Int = 30,
    /** Раньше, если расчёт ошибся больше, чем на столько метров. */
    val driftM: Int = 10,
    /** Но не чаще, чем раз в столько секунд. */
    val pauseSecs: Int = 5,
) {
    public companion object
}

/** Частота обмена, которая действует в отряде. */
@Serializable
public data class SquadPace(
    val rule: Pace = Pace(),
    /** Место старше этого устарело, миллисекунды. */
    val freshMs: Long = 60_000,
    /** Кто и когда её задал. `null`: обычная, её никто не менял. */
    val setBy: Long? = null,
    val setAt: Long? = null,
)

/** Карта, которую предлагает кто-то из отряда. */
@Serializable
public data class MapOffer(
    /** SHA-256 файла: 64 строчных шестнадцатеричных знака. */
    val map: String,
    val name: String,
    val bytes: Long,
    val author: Long,
    /** `null`: лежит как в файле. */
    val place: MapPlace? = null,
    /** От 0 до 1. */
    val opacity: Double,
    val state: OfferState,
    /** От 0 до 1. */
    val progress: Double = 0.0,
)

/** Как карту передвинули: масштаб, поворот по часовой в градусах, потом сдвиг. Всё от начала плоскости Меркатора. */
@Serializable
public data class MapPlace(val scale: Double, val turn: Double, val dx: Double, val dy: Double)

@Serializable
public enum class OfferState {
    @SerialName("offered") Offered,
    @SerialName("loading") Loading,
    /** Файл целый, отпечаток сверен. */
    @SerialName("done") Done,
    /** Автор давно недоступен или файл не записался. Согласиться можно снова. */
    @SerialName("failed") Failed,
}

/** Сервер, с которым этот телефон держит связь. */
@Serializable
public data class Server(
    val card: ServerCard,
    /** Ключ AES-256 в Base64 для карт и журналов. Меняется вместе с кодом отряда. */
    val filesKey: String,
    /** Отряд о сервере знает. */
    val shared: Boolean,
    /** Кто рассказал о нём последним. */
    val sharedBy: Long? = null,
    /** Сколько записей ждёт, пока связь с сервером вернётся. */
    val waiting: Int = 0,
)

@Serializable
public data class ServerCard(
    /** Не меняется, даже если у сервера сменился адрес. */
    val id: String,
    val name: String,
    /** Адреса вида `http://192.168.1.20:47800`, пробовать по порядку. */
    val addresses: List<String>,
    /** Ключ AES-256 в Base64: им закрывают код отряда, который телефон передаёт компьютеру. */
    val key: String,
)

/** Что записано в коде или ссылке. */
@Serializable
public data class CodeContent(
    /** Название отряда. `null`: компьютер ещё без отряда, его передаст телефон. */
    val squad: String? = null,
    /** Это тот отряд, который сейчас открыт. */
    val thisSquad: Boolean,
    val ended: Boolean,
    val server: ServerCard? = null,
)

@Serializable
public data class Place(val lat: Double, val lon: Double)

@Serializable
public enum class LinkState {
    @SerialName("good") Good,
    @SerialName("weak") Weak,
}

@Serializable
public data class Player(
    val id: Long,
    val callsign: String? = null,
    val color: Paint = Paint.Ready(0),
    /** Компьютер отряда, а не человек. */
    val server: Boolean = false,
    val vitals: Vitals,
    val vitalsSince: Long? = null,
    val place: Place? = null,
    /** Куда человек идёт. `null`: ещё никуда не шёл. */
    val course: Double? = null,
    /** Метры в секунду. */
    val speed: Double = 0.0,
    /** Погрешность места, метры. */
    val accuracy: Double = 0.0,
    val placeAt: Long? = null,
    val lastHeard: Long,
    /** Есть только у тех, с кем прямое соединение. */
    val link: LinkState? = null,
    /** Самая свежая новость о человеке, пришедшая по Bluetooth: от него самого или через других. */
    val byBluetooth: Long? = null,
    /** То же через сервер. Чего телефон уже знает, сервер ему не шлёт. */
    val byServer: Long? = null,
    /** След включён. Точек в нём может ещё не быть. */
    val trailOn: Boolean = false,
    val trail: List<TrailPiece> = emptyList(),
)

/** Кусок следа, пройденный без разрывов связи в одном состоянии. */
@Serializable
public data class TrailPiece(
    /** Номер состояния. */
    val vitals: Int,
    /** Цвет состояния. `null`: цвет самого бойца. */
    val paint: Paint? = null,
    val points: List<Place>,
)

@Serializable
public data class Marker(
    val author: Long,
    val slot: Int,
    /** `null`: у метки свой рисунок. */
    val kind: MarkerKind? = null,
    /** Название своей метки. */
    val title: String? = null,
    /** Имя рисунка своей метки. `null`, пока он не пришёл. */
    val picture: String? = null,
    val place: Place,
    val authorCallsign: String? = null,
    val expiresAt: Long,
) {
    val id: String get() = "$author-$slot"
}
