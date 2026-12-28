package app.meshmap.session

import android.util.Base64
import app.meshmap.bluetooth.Radio
import app.meshmap.bluetooth.RadioEvent
import app.meshmap.bluetooth.RadioState
import app.meshmap.engine.Action
import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.MeshEngine
import app.meshmap.engine.Outcome
import app.meshmap.engine.Place
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Track
import app.meshmap.geo.Course
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.error
import app.meshmap.journal.info
import app.meshmap.journal.warn
import app.meshmap.location.GpsFix
import app.meshmap.location.GpsState
import app.meshmap.location.Navigator
import app.meshmap.server.HandOver
import app.meshmap.server.ServerEvent
import app.meshmap.server.ServerLink
import app.meshmap.server.ServerStatus
import app.meshmap.server.ServerTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Соединяет ядро с железом: события Bluetooth, GPS и сервера идут в ядро, его указания обратно.
 *
 * Ядром владеет один поток, поэтому блокировок здесь нет.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class DeviceSession(
    openEngine: () -> MeshEngine,
    private val radioDevice: Radio,
    private val navigator: Navigator,
    private val serverLink: ServerLink,
    private val presence: Presence,
    private val journal: Journal,
    private val scope: CoroutineScope,
) : GameSession {

    private val engineThread = Dispatchers.Default.limitedParallelism(1)
    private val engine by lazy(LazyThreadSafetyMode.NONE, openEngine)

    private val snapshotFlow = MutableStateFlow<Snapshot?>(null)
    override val snapshot: StateFlow<Snapshot?> = snapshotFlow

    override val radio: StateFlow<RadioStatus> = radioDevice.state.mapState { it.toStatus() }
    override val gps: StateFlow<GpsStatus> = navigator.state.mapState { it.toStatus() }
    override val server: StateFlow<ServerStatus?> = serverLink.status

    private val course = Course()
    private val courseFlow = MutableStateFlow<Double?>(null)

    override val self: StateFlow<SelfPlace?> =
        combine(navigator.fix, courseFlow, navigator.state) { fix, course, state ->
            fix?.let { SelfPlace(Place(it.lat, it.lon), it.accuracy, course, live = state is GpsState.Found) }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    override val heading: StateFlow<Double?> = navigator.heading

    init {
        scope.launch(engineThread) {
            apply(engine.restore())
            launch { radioDevice.events.collect { dispatch(it.toEvent()) } }
            launch { serverLink.events.collect { dispatch(it.toEvent()) } }
            launch { navigator.fix.filterNotNull().collect(::onFix) }
            launch { presence.vitals.collect { dispatch(Event.SetVitals(it)) } }
            launch { presence.quits.collect { turnOff() } }
            launch { notices().collect(presence::show) }
            launch { tick() }
        }
        scope.launch { radio.collect { journal.info(Part.Bluetooth, "state", "Bluetooth: $it") } }
    }

    override suspend fun request(command: Event.Command): Refusal? =
        withContext(engineThread) { dispatch(command)?.refusal }

    override suspend fun connectServer(link: String): ServerRefusal? = tryToConnect(link).also { refusal ->
        if (refusal != null) journal.warn(Part.Server, "connect_refused", "Подключить сервер не вышло", "reason" to refusal)
    }

    private suspend fun tryToConnect(link: String): ServerRefusal? {
        val content = readCode(link)
        val server = content?.server ?: return ServerRefusal.NotAServer
        // Карта без отряда к серверу не подключается, и код её никому не нужен.
        val game = snapshot.value?.game?.takeUnless { it.solo } ?: return ServerRefusal.OtherSquad
        if (content.squad == null) {
            when (serverLink.handOver(server, game.code)) {
                HandOver.Done -> Unit
                HandOver.Busy -> return ServerRefusal.OtherSquad
                HandOver.NoAnswer -> return ServerRefusal.NoAnswer
            }
        }
        return when (request(Event.ConnectServer(link))) {
            null -> null
            Refusal.OtherSquad -> ServerRefusal.OtherSquad
            else -> ServerRefusal.NotAServer
        }
    }

    override suspend fun track(id: Long): Track = withContext(engineThread) { engine.track(id) }

    override suspend fun picture(id: String): ByteArray? = withContext(engineThread) { engine.picture(id) }

    override suspend fun readCode(code: String): CodeContent? = withContext(engineThread) { engine.readCode(code) }

    override fun setCompassEnabled(enabled: Boolean): Unit = navigator.setCompassEnabled(enabled)

    override fun refreshDevices() {
        radioDevice.refresh()
        navigator.refresh()
        serverLink.hurry()
        scope.launch(engineThread) { presence.refresh() }
    }

    override fun retryServer(): Unit = serverLink.hurry()

    override fun turnOff() {
        scope.launch(engineThread) {
            journal.info(Part.App, "turned_off", "Приложение выключил игрок")
            radioDevice.stop()
            navigator.stop()
            serverLink.follow(null)
            // Поток ядра занят до самого конца, поэтому включить всё обратно уже некому.
            presence.turnOff()
        }
    }

    /**
     * Меняется, только когда меняется текст. В режиме «Только карта» уведомление нужно, лишь пока пишется трек:
     * без службы система отбирает GPS у свёрнутого приложения.
     */
    private fun notices(): Flow<Notice?> = combine(snapshotFlow.filterNotNull(), radio, gps) { snapshot, radio, gps ->
        snapshot.game?.takeIf { !it.solo || snapshot.recording.on }?.let { noticeOf(it, radio, gps, snapshot.recording, snapshot.buttons) }
    }.distinctUntilChanged()

    private suspend fun tick() {
        while (scope.isActive) {
            dispatch(Event.Tick)
            delay(TICK_MS)
        }
    }

    /** Место, оставшееся с прошлого раза, соседям не отправляем. */
    private fun onFix(fix: GpsFix) {
        if (navigator.state.value !is GpsState.Found) return
        courseFlow.value = course.moved(Place(fix.lat, fix.lon), fix.accuracy, fix.course)
        dispatch(Event.Fix(fix.lat, fix.lon, courseFlow.value, fix.speed, fix.accuracy, fix.gpsTimeMs))
    }

    private fun dispatch(event: Event): Outcome? =
        try {
            engine.dispatch(event).also(::apply)
        } catch (error: IllegalStateException) {
            // Один плохой пакет не должен ронять игру.
            journal.error(Part.Core, "refused_event", "Ядро не приняло событие", error, "kind" to event::class.simpleName)
            null
        }

    private fun apply(outcome: Outcome) {
        outcome.actions.forEach(::perform)
        if (outcome.changed) {
            val next = engine.snapshot()
            snapshotFlow.value = next
            follow(next)
        }
    }

    private fun perform(action: Action) = when (action) {
        is Action.StartRadio -> radioDevice.start(UUID.fromString(action.service), action.me)
        Action.StopRadio -> {
            radioDevice.stop()
            serverLink.restart()
        }
        is Action.Connect -> radioDevice.connect(action.peer)
        is Action.Disconnect -> if (action.link.isServer) serverLink.disconnect(action.link) else radioDevice.disconnect(action.link)
        is Action.Send -> {
            val packet = Base64.decode(action.data, Base64.NO_WRAP)
            if (action.link.isServer) serverLink.send(action.link, packet) else radioDevice.send(action.link, packet)
        }
    }

    private val Int.isServer get() = this >= ServerLink.FIRST_LINK

    /** GPS и сервер работают, пока открыта карта. */
    private fun follow(snapshot: Snapshot) {
        val game = snapshot.game
        if (game == null) navigator.stop() else navigator.start()
        serverLink.follow(game?.server?.let { ServerTarget(it.card, it.filesKey, game.me) })
    }

    private fun <T, R> StateFlow<T>.mapState(transform: (T) -> R): StateFlow<R> =
        (this as Flow<T>).map { transform(it) }.stateIn(scope, SharingStarted.Eagerly, transform(value))

    private companion object {
        const val TICK_MS = 1_000L
    }
}

private fun RadioEvent.toEvent(): Event = when (this) {
    is RadioEvent.PeerSeen -> Event.PeerSeen(peer, rssi)
    is RadioEvent.ConnectFailed -> Event.ConnectFailed(peer)
    is RadioEvent.LinkUp -> Event.LinkUp(link, outgoing, mtu)
    is RadioEvent.LinkDown -> Event.LinkDown(link)
    is RadioEvent.LinkRssi -> Event.LinkRssi(link, rssi)
    is RadioEvent.Packet -> Event.Packet(link, Base64.encodeToString(bytes, Base64.NO_WRAP))
}

private fun ServerEvent.toEvent(): Event = when (this) {
    is ServerEvent.LinkUp -> Event.LinkUp(link, outgoing = true, ServerLink.MTU, server = true)
    is ServerEvent.LinkDown -> Event.LinkDown(link)
    is ServerEvent.Packet -> Event.Packet(link, Base64.encodeToString(bytes, Base64.NO_WRAP))
}

private fun RadioState.toStatus() = when (this) {
    RadioState.Ready -> RadioStatus.Ready
    RadioState.Off -> RadioStatus.Off
    RadioState.Denied -> RadioStatus.Denied
    RadioState.Unsupported -> RadioStatus.Unsupported
}

private fun GpsState.toStatus() = when (this) {
    GpsState.Off -> GpsStatus.Off
    GpsState.Denied -> GpsStatus.Denied
    is GpsState.Searching -> GpsStatus.Searching(satellites)
    is GpsState.Found -> GpsStatus.Found(satellites, accuracy)
}
