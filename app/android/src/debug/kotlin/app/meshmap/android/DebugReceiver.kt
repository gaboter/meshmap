package app.meshmap.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.engine.Event
import app.meshmap.engine.Player
import app.meshmap.location.GpsFix
import app.meshmap.location.GpsNavigator
import app.meshmap.location.GpsState
import app.meshmap.location.Navigator
import app.meshmap.map.MapCamera
import app.meshmap.server.PastVpn
import app.meshmap.session.GameSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Управление с компьютера, только в отладочной сборке:
 * `adb shell am broadcast -n app.meshmap/.android.DebugReceiver --es command <событие в JSON и Base64>`.
 *
 * Без команды просто отвечает, что сейчас происходит. Координаты в ответ не попадают.
 * `--es reach 192.168.1.16:47800` проверяет, дойдёт ли телефон до компьютера обычным путём и мимо VPN.
 */
class DebugReceiver : BroadcastReceiver(), KoinComponent {

    private val session: GameSession by inject()
    private val scope: CoroutineScope by inject()
    private val navigator: Navigator by inject()
    private val camera: MapCamera by inject()
    private val maps: MyMaps by inject()
    private val offline: OfflineMaps by inject()
    private val pastVpn: PastVpn by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra("command")?.let(::decode)
        val reach = intent.getStringExtra("reach")
        val result = goAsync()
        scope.launch {
            val answer = command?.let { execute(it) } ?: reach?.let { "обычный путь: ${reach(it, Socket())}\nмимо VPN: ${reach(it, pastVpn.createSocket())}" }
            result.resultData = report() + (answer?.let { "\n$it" } ?: "")
            result.finish()
        }
    }

    private fun decode(command: String): Event =
        Json.decodeFromString(Event.serializer(), String(Base64.decode(command, Base64.DEFAULT)))

    /** Место подставляем вместо спутникового, чтобы пройти маршрут, не вставая из-за стола. */
    private suspend fun execute(event: Event): String? = when (event) {
        is Event.Command -> session.request(event)?.let { "отказ: $it" }
        is Event.Fix -> {
            (navigator as GpsNavigator).run {
                state.value = GpsState.Found(satellites = 0, event.accuracy)
                heading.value = event.heading
                fix.value = GpsFix(event.lat, event.lon, event.accuracy, event.speed, course = null, System.currentTimeMillis())
            }
            null
        }
        else -> "такое событие приходит только от Bluetooth"
    }

    private suspend fun reach(address: String, socket: Socket): String = withContext(Dispatchers.IO) {
        try {
            socket.use { it.connect(InetSocketAddress(address.substringBefore(':'), address.substringAfter(':').toInt()), REACH_MS) }
            "дошёл"
        } catch (error: IOException) {
            "нет, $error"
        }
    }

    private fun report(): String {
        val snapshot = session.snapshot.value ?: return "загружается"
        val game = snapshot.game
        return buildString {
            appendLine("я=${snapshot.callsign} bluetooth=${session.radio.value} gps=${session.gps.value} место=${session.self.value != null}")
            appendLine("масштаб=${camera.view?.zoom} слежение=${camera.follow} карты=${maps.maps.value.count { it.shown }}/${maps.maps.value.size}")
            offline.regions.value.forEach { appendLine("область ${it.id}: ${it.state}, ${it.bytes} байт") }
            session.server.value?.let { appendLine("сервер=${it.phase} пробуем=${it.trying} рядом=${it.local} телефонов=${it.phones.size}") }
            appendLine("запись=${snapshot.recording} треков=${snapshot.tracks.size}")
            if (game == null) return@buildString
            appendLine("отряд=${game.name} карта без отряда=${game.solo} код=${game.code}")
            game.players.forEach { appendLine(describe(it, me = it.id == game.me)) }
            game.markers.forEach { appendLine("метка ${it.kind} от ${it.authorCallsign}, слот ${it.slot}") }
        }
    }

    private fun describe(player: Player, me: Boolean): String {
        fun age(time: Long?) = time?.let { "${(System.currentTimeMillis() - it) / 1000} с" }
        return "${if (me) "я" else "боец"} ${player.id} ${player.callsign} ${player.vitals} связь=${player.link} " +
            "слышал=${age(player.lastHeard)} место=${age(player.placeAt)}"
    }

    private companion object {
        const val REACH_MS = 4_000
    }
}
