package app.meshmap.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
public enum class MarkerKind {
    @SerialName("infantry") Infantry,
    @SerialName("vehicle") Vehicle,
    @SerialName("mortar") Mortar,
    @SerialName("sniper") Sniper,
    @SerialName("danger") Danger,
    @SerialName("rally") Rally,
    @SerialName("medic") Medic,
    @SerialName("ammo") Ammo,
}

/** Что произошло. Имена и поля совпадают с `core/engine/src/api.rs`. */
@Serializable
public sealed interface Event {

    /** События от железа. */
    @Serializable
    public sealed interface Device : Event

    /** Просьбы игрока. */
    @Serializable
    public sealed interface Command : Event

    @Serializable @SerialName("tick")
    public data object Tick : Device

    @Serializable @SerialName("peerSeen")
    public data class PeerSeen(
        val peer: Long,
        /** Сила его рекламы, дБм. `null`: телефон её не измерил. */
        val rssi: Int? = null,
    ) : Device

    @Serializable @SerialName("connectFailed")
    public data class ConnectFailed(val peer: Long) : Device

    @Serializable @SerialName("linkUp")
    public data class LinkUp(
        val link: Int,
        val outgoing: Boolean,
        val mtu: Int,
        /** Соединение с сервером, а не Bluetooth. */
        val server: Boolean = false,
    ) : Device

    @Serializable @SerialName("linkDown")
    public data class LinkDown(val link: Int) : Device

    @Serializable @SerialName("linkRssi")
    public data class LinkRssi(val link: Int, val rssi: Int) : Device

    /** [data] в Base64. */
    @Serializable @SerialName("packet")
    public data class Packet(val link: Int, val data: String) : Device

    @Serializable @SerialName("fix")
    public data class Fix(
        val lat: Double,
        val lon: Double,
        /** Куда я иду. `null`: пока никуда не шёл. */
        val course: Double?,
        val speed: Double,
        val accuracy: Double,
        val gpsTimeMs: Long?,
    ) : Device

    @Serializable @SerialName("setCallsign")
    public data class SetCallsign(val callsign: String) : Command

    @Serializable @SerialName("setColor")
    public data class SetColor(val color: Paint) : Command

    /** Изменить кнопку состояния. [id] `null`: добавить новую. */
    @Serializable @SerialName("putButton")
    public data class PutButton(val id: Int?, val title: String, val sign: Int, val paint: Paint) : Command

    /** Убрать кнопку. Если я сейчас в этом состоянии, стану «Жив». */
    @Serializable @SerialName("removeButton")
    public data class RemoveButton(val id: Int) : Command

    /** Вернуть «Жив», «Ранен» или «Мёртв» такими, какими они были. */
    @Serializable @SerialName("restoreButton")
    public data class RestoreButton(val id: Int) : Command

    @Serializable @SerialName("createSquad")
    public data class CreateSquad(val name: String, val durationSecs: Long) : Command

    @Serializable @SerialName("joinSquad")
    public data class JoinSquad(val code: String) : Command

    @Serializable @SerialName("openSolo")
    public data object OpenSolo : Command

    @Serializable @SerialName("resumeGame")
    public data class ResumeGame(val game: Long) : Command

    @Serializable @SerialName("deleteGame")
    public data class DeleteGame(val game: Long) : Command

    @Serializable @SerialName("leaveGame")
    public data object LeaveGame : Command

    @Serializable @SerialName("setVitals")
    public data class SetVitals(val vitals: Int) : Command

    @Serializable @SerialName("placeMarker")
    public data class PlaceMarker(
        val lat: Double,
        val lon: Double,
        val kind: MarkerKind,
        val lifetimeSecs: Long,
    ) : Command

    /** Метка со своим рисунком. [image] это готовый маленький файл в Base64. */
    @Serializable @SerialName("placeOwnMarker")
    public data class PlaceOwnMarker(
        val lat: Double,
        val lon: Double,
        val title: String,
        val image: String,
        val lifetimeSecs: Long,
    ) : Command

    @Serializable @SerialName("removeMarker")
    public data class RemoveMarker(val slot: Int) : Command

    @Serializable @SerialName("prolongMarker")
    public data class ProlongMarker(val author: Long, val slot: Int, val bySecs: Long) : Command

    @Serializable @SerialName("watchTrail")
    public data class WatchTrail(val player: Long, val on: Boolean) : Command

    /** Частота обмена на весь отряд. Меняют капитан и сервер. */
    @Serializable @SerialName("setPace")
    public data class SetPace(val pace: Pace) : Command

    /** Следы сразу всех остальных. */
    @Serializable @SerialName("watchTrails")
    public data class WatchTrails(val on: Boolean) : Command

    @Serializable @SerialName("watchMyTrail")
    public data class WatchMyTrail(val on: Boolean) : Command

    /** Капитан меняет код отряда. [remove]: кого при этом исключить. */
    @Serializable @SerialName("changeCode")
    public data class ChangeCode(val remove: Long? = null) : Command

    /** Подключиться к серверу из кода или ссылки и рассказать о нём отряду. */
    @Serializable @SerialName("connectServer")
    public data class ConnectServer(val code: String) : Command

    /** Раздавать сервер отряду. Перестать может тот, кто раздал, или капитан. */
    @Serializable @SerialName("shareServer")
    public data class ShareServer(val on: Boolean) : Command

    /** Отключить сервер только на этом телефоне. */
    @Serializable @SerialName("disconnectServer")
    public data object DisconnectServer : Command

    /** Предложить отряду файл карты по пути [path]. Качают его только те, кто согласится. */
    @Serializable @SerialName("shareMap")
    public data class ShareMap(
        val path: String,
        val name: String,
        val place: MapPlace?,
        val opacity: Double,
    ) : Command

    /** Качать предложенную карту в файл [into]. [map] это её отпечаток. */
    @Serializable @SerialName("acceptMap")
    public data class AcceptMap(val map: String, val into: String) : Command

    /** Отклонить или забыть предложение. Повторно оно не всплывёт. */
    @Serializable @SerialName("declineMap")
    public data class DeclineMap(val map: String) : Command

    @Serializable @SerialName("recordTrack")
    public data class RecordTrack(val on: Boolean) : Command

    @Serializable @SerialName("deleteTrack")
    public data class DeleteTrack(val track: Long) : Command
}

/** Вопросы о том, чего нет в снимке, потому что оно большое или нужно редко. */
@Serializable
internal sealed interface Query {
    @Serializable @SerialName("track")
    data class Track(val track: Long) : Query

    @Serializable @SerialName("picture")
    data class Picture(val picture: String) : Query

    @Serializable @SerialName("links")
    data object Links : Query

    @Serializable @SerialName("readCode")
    data class ReadCode(val code: String) : Query
}

/** Что ядро просит сделать со связью. */
@Serializable
public sealed interface Action {

    @Serializable @SerialName("startRadio")
    public data class StartRadio(val service: String, val me: Long) : Action

    @Serializable @SerialName("stopRadio")
    public data object StopRadio : Action

    @Serializable @SerialName("connect")
    public data class Connect(val peer: Long) : Action

    @Serializable @SerialName("disconnect")
    public data class Disconnect(val link: Int) : Action

    @Serializable @SerialName("send")
    public data class Send(val link: Int, val data: String) : Action
}

/** Почему просьба не выполнена. */
@Serializable
public enum class Refusal {
    @SerialName("notAnInvite") NotAnInvite,
    @SerialName("newerVersion") NewerVersion,
    @SerialName("gameEnded") GameEnded,
    @SerialName("pictureTooBig") PictureTooBig,
    /** В коде нет сервера. */
    @SerialName("notAServer") NotAServer,
    /** У этого сервера другой отряд. */
    @SerialName("otherSquad") OtherSquad,
    /** Карта слишком большая, чтобы отдавать её по Bluetooth. */
    @SerialName("mapTooBig") MapTooBig,
    /** Файл карты не читается. */
    @SerialName("mapUnreadable") MapUnreadable,
}

@Serializable
public data class Outcome(
    val actions: List<Action> = emptyList(),
    val changed: Boolean = false,
    val refusal: Refusal? = null,
)
