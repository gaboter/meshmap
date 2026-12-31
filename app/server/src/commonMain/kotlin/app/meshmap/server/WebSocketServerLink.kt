package app.meshmap.server

import app.meshmap.engine.ServerCard
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import app.meshmap.journal.warn
import app.meshmap.net.Http
import app.meshmap.net.HttpAnswer
import app.meshmap.net.HttpRequest
import app.meshmap.net.Socket
import app.meshmap.net.SocketListener
import app.meshmap.server.ServerStatus.Phase
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.FileSystem
import okio.GzipSink
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.buffer
import okio.use

/** Что рассказать серверу о телефоне: по этому потом разбирают журналы. */
public data class PhoneInfo(val device: String, val system: String, val app: String)

/** [bypass]: ещё одна дорога, мимо VPN. */
public class WebSocketServerLink(
    private val http: Http,
    private val phone: PhoneInfo,
    private val journal: Journal,
    scope: CoroutineScope,
    private val bypass: Bypass? = null,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ServerLink, MapServer {

    private sealed interface Frame {
        data object Opened : Frame
        class Binary(val bytes: ByteArray) : Frame
        class Text(val text: String) : Frame
        class Closed(val reason: String) : Frame
    }

    /** Адрес сервера и дорога к нему: через VPN или мимо. */
    private class Way(val address: String, val http: Http)

    /** Одно соединение WebSocket. Всё, что с ним происходит, приходит в [frames] по порядку. */
    private class Connection(val link: Int, val way: Way, val frames: Channel<Frame>, val socket: Socket) {
        /** Ключ последнего письма, которое открылось. `null`: ещё не известно, наш ли это сервер. */
        @Volatile var openedWith: String? = null
    }

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; classDiscriminator = "type" }

    private val target = MutableStateFlow<ServerTarget?>(null)
    private val restarts = MutableStateFlow(0)

    /** Больше одного соединения сразу не бывает. */
    @Volatile private var current: Connection? = null

    /** Как сервер сейчас на связи. По остальным адресам может ответить чужой. */
    @Volatile private var live: Way? = null
    private var nextLink = ServerLink.FIRST_LINK
    private val start = TimeSource.Monotonic.markNow()
    private val hurries = Channel<Unit>(Channel.CONFLATED)
    private val outgoing = Channel<ServerEvent>(Channel.UNLIMITED)

    private val statusFlow = MutableStateFlow<ServerStatus?>(null)
    private val filesFlow = MutableStateFlow<List<ServerFile>>(emptyList())

    override val status: StateFlow<ServerStatus?> = statusFlow
    override val files: StateFlow<List<ServerFile>> = filesFlow
    override val events: Flow<ServerEvent> = outgoing.receiveAsFlow()

    init {
        scope.launch(Dispatchers.IO) {
            // Новый код отряда меняет только ключ, соединение от этого рвать незачем.
            combine(target.map { it?.copy(filesKey = "") }, restarts, ::Pair)
                .distinctUntilChanged()
                .collectLatest { (target) ->
                    statusFlow.value = null
                    filesFlow.value = emptyList()
                    if (target != null) stayConnected(usable(target.card.addresses))
                }
        }
    }

    override fun follow(target: ServerTarget?) {
        this.target.value = target
    }

    override fun restart(): Unit = restarts.update { it + 1 }

    override fun send(link: Int, packet: ByteArray) {
        if (connection(link)?.socket?.send(packet) == true) sent(packet.size)
    }

    override fun disconnect(link: Int) {
        connection(link)?.frames?.trySend(Frame.Closed("ядро отключилось"))
    }

    private fun connection(link: Int) = current?.takeIf { it.link == link }

    override fun hurry() {
        hurries.trySend(Unit)
    }

    override suspend fun handOver(card: ServerCard, code: String): HandOver = withContext(Dispatchers.IO) {
        val body = Seal(card.key).close(code.encodeToByteArray())
        for (way in ways(usable(card.addresses))) {
            val answer = try {
                way.http.send(HttpRequest("${way.address}/join", body = body, timeoutMs = HAND_OVER_MS)) { it.code }
            } catch (_: IOException) {
                continue
            }
            when (answer) {
                HTTP_DONE -> return@withContext HandOver.Done
                HTTP_CONFLICT -> return@withContext HandOver.Busy
                else -> journal.warn(Part.Server, "join_refused", "Компьютер не принял отряд", "answer" to answer)
            }
        }
        HandOver.NoAnswer
    }

    override suspend fun download(file: ServerFile, into: Path, onProgress: (bytes: Long) -> Unit): Unit = withContext(Dispatchers.IO) {
        if (FileSystem.SYSTEM.metadataOrNull(into)?.size == file.bytes) return@withContext
        FileSystem.SYSTEM.openReadWrite(into).use { out ->
            // Часть, которую не успели дописать, качаем заново.
            val first = if (out.size() < file.bytes) (out.size() / Seal.PART).toInt() else 0
            val had = first.toLong() * Seal.PART
            out.resize(had)
            onProgress(had)
            val seal = seal()
            request("files/${file.id}?from=$first") { answer ->
                // Запечатанное чуть длиннее самого файла.
                val counted = CountingSource(answer.body) { onProgress((had + it).coerceAtMost(file.bytes)) }
                var written = had
                seal.openFile(counted.buffer(), first) { part ->
                    if (written + part.size > file.bytes) throw IOException("Файл больше обещанного")
                    out.write(written, part, 0, part.size)
                    written += part.size
                }
            }
        }
    }

    /** Отправляет строки журнала. */
    public suspend fun sendJournal(lines: ByteArray): Unit = withContext(Dispatchers.IO) {
        val packed = Buffer().also { bytes -> GzipSink(bytes).buffer().use { it.write(lines) } }
        request("logs?player=${target.value?.player}", seal().close(packed.readByteArray())) {}
    }

    // --- Соединение

    private suspend fun stayConnected(addresses: List<String>) {
        statusFlow.value = ServerStatus(Phase.Connecting, now())
        var pause = FIRST_PAUSE_MS
        var reported = false
        while (true) {
            val started = TimeSource.Monotonic.markNow()
            // По адресу Wi-Fi в чужой сети может ответить кто угодно, тогда пробуем следующий.
            change { it.copy(trying = true) }
            val worked = ways(addresses).any { talk(it) }
            change { it.copy(trying = false) }
            if (!worked && !reported) journal.warn(Part.Server, "unreachable", "До сервера не достучаться", "addresses" to addresses.size)
            reported = !worked
            // Сервер, который сразу отключает, иначе получал бы нас каждую секунду.
            if (worked && started.elapsedNow() > STEADY_MS.milliseconds) pause = FIRST_PAUSE_MS
            withTimeoutOrNull(pause) { hurries.receive() }?.let { pause = FIRST_PAUSE_MS }
            pause = (pause * 2).coerceAtMost(LONGEST_PAUSE_MS)
        }
    }

    /** Держит одно соединение до обрыва. `true`, если это действительно был наш сервер. */
    private suspend fun talk(way: Way): Boolean {
        val link = nextLink++
        val frames = Channel<Frame>(Channel.UNLIMITED)
        val socket = way.http.openSocket("${way.address}/mesh", Listener(frames))
        val connection = Connection(link, way, frames, socket)
        // Прощание из очереди успевает уйти, только если закрывать соединение по-хорошему.
        var alive = false
        try {
            if (withTimeoutOrNull(if (way.address.isLocal) OPEN_NEAR_MS else OPEN_MS) { frames.receive() } !is Frame.Opened) return false
            alive = true
            current = connection
            outgoing.send(ServerEvent.LinkUp(link))
            val reason = listen(link, connection)
            alive = reason != SILENT
            if (connection.openedWith != null) lost(reason)
            return connection.openedWith != null
        } finally {
            live = null
            if (!alive || !socket.close()) socket.cancel()
            if (current != null) {
                current = null
                outgoing.trySend(ServerEvent.LinkDown(link))
            }
        }
    }

    /** Принимает всё, что приходит, и возвращает причину обрыва. */
    private suspend fun listen(link: Int, connection: Connection): String = coroutineScope {
        val helpers = launch {
            launch { greet(connection) }
            launch { ping(connection.socket) }
            launch {
                delay(KNOW_MS)
                if (connection.openedWith == null) connection.frames.trySend(Frame.Closed("это не наш сервер"))
            }
        }
        var reason: String? = null
        while (reason == null) {
            when (val frame = withTimeoutOrNull(SILENCE_MS) { connection.frames.receive() }) {
                null -> reason = SILENT
                Frame.Opened -> Unit
                is Frame.Binary -> {
                    received(frame.bytes.size)
                    outgoing.send(ServerEvent.Packet(link, frame.bytes))
                }
                is Frame.Text -> {
                    received(frame.text.length)
                    read(frame.text, connection)
                }
                is Frame.Closed -> reason = frame.reason
            }
        }
        helpers.cancel()
        reason
    }

    /** После смены кода отряда ключ другой. Сервер узнаёт его чуть позже нас, поэтому повторяем, пока не ответит. */
    private suspend fun greet(connection: Connection) {
        target.collectLatest { target ->
            while (target != null && connection.openedWith != target.filesKey) {
                val hello = Letter.Hello(target.player, phone.device, phone.system, phone.app)
                val sealed = Seal(target.filesKey).close(json.encodeToString(Letter.serializer(), hello).encodeToByteArray())
                connection.socket.write(Note(sealed = BASE64.encode(sealed)))
                delay(GREET_MS)
            }
        }
    }

    private suspend fun ping(socket: Socket) {
        while (true) {
            socket.write(Note(ping = clock()))
            delay(PING_MS)
        }
    }

    private fun clock() = start.elapsedNow().inWholeMilliseconds

    private fun Socket.write(note: Note) {
        val text = json.encodeToString(Note.serializer(), note)
        if (send(text)) sent(text.length)
    }

    private fun read(text: String, connection: Connection) {
        try {
            val note = json.decodeFromString(Note.serializer(), text)
            note.pong?.let { asked ->
                val delay = (clock() - asked).toInt()
                change { it.copy(delay = delay) }
            }
            note.sealed?.let { open(it, connection) }
        } catch (error: SerializationException) {
            journal.warn(Part.Server, "bad_message", "Непонятное сообщение сервера", "kind" to error::class.simpleName)
        } catch (_: IllegalArgumentException) {
            // Не Base64. Такое пропускаем, как и письмо с чужим ключом.
        }
    }

    /** Закрыть письмо ключом отряда может только наш сервер: если открылось, значит, это он. */
    private fun open(sealed: String, connection: Connection) {
        val key = target.value?.filesKey ?: return
        val plain = Seal(key).open(BASE64.decode(sealed)) ?: return
        if (connection.openedWith == null) online(connection.way)
        connection.openedWith = key
        when (val letter = json.decodeFromString(Letter.serializer(), plain.decodeToString())) {
            is Letter.Status -> change { it.copy(phones = letter.phones.toSet()) }
            is Letter.Maps -> filesFlow.value = letter.maps
                // Из отпечатка потом строится имя файла.
                .filter { FINGERPRINT.matches(it.id) && it.bytes > 0 }
                .map { ServerFile(it.id, it.name, it.bytes, it.place, it.opacity.coerceIn(0f, 1f)) }
            is Letter.Hello -> Unit
        }
    }

    private fun seal() = Seal(target.value?.filesKey ?: throw IOException("Сервера нет"))

    /** [body] есть: это POST. */
    private suspend fun request(path: String, body: ByteArray? = null, read: (HttpAnswer) -> Unit) {
        val way = live ?: throw IOException("Сервер не на связи")
        way.http.send(HttpRequest("${way.address}/$path", body = body)) { answer ->
            when {
                answer.isGood -> read(answer)
                answer.code == HTTP_TOO_MANY || answer.code == HTTP_UNAVAILABLE -> throw ServerBusy(answer.waitMs)
                else -> throw IOException("Сервер ответил ${answer.code}")
            }
        }
    }

    private val HttpAnswer.waitMs: Long
        get() = (header("Retry-After")?.toLongOrNull() ?: BUSY_SECONDS).coerceIn(1, LONGEST_BUSY_SECONDS) * 1_000

    /** С включённым VPN к каждому адресу пробуем обе дороги: домой сначала мимо него, в интернет сначала через него. */
    private fun ways(addresses: List<String>) = addresses.flatMap { address ->
        val roads = when {
            bypass?.isNeeded != true -> listOf(http)
            address.isLocal -> listOf(bypass.http, http)
            else -> listOf(http, bypass.http)
        }
        roads.map { Way(address, it) }
    }

    private fun usable(addresses: List<String>) = inOrder(addresses).filter(::isUsable)

    // --- Состояние

    private fun change(edit: (ServerStatus) -> ServerStatus) = statusFlow.update { it?.let(edit) }

    private fun online(way: Way) {
        val local = way.address.isLocal
        live = way
        journal.info(Part.Server, "online", "Связь с сервером есть", "way" to if (local) "Wi-Fi" else "интернет", "past_vpn" to (way.http == bypass?.http))
        change { it.copy(phase = Phase.Online, trying = false, since = now(), local = local) }
    }

    private fun lost(reason: String) {
        journal.warn(Part.Server, "lost", "Связь с сервером оборвалась", "reason" to reason)
        change { it.copy(phase = Phase.Lost, since = now(), brokenAt = now(), delay = null, phones = emptySet()) }
    }

    private fun sent(bytes: Int) = change { it.copy(sentAt = now(), sentBytes = it.sentBytes + bytes) }

    private fun received(bytes: Int) = change { it.copy(receivedAt = now(), receivedBytes = it.receivedBytes + bytes) }

    private class Listener(private val frames: Channel<Frame>) : SocketListener {
        override fun onOpen() = put(Frame.Opened)
        override fun onText(text: String) = put(Frame.Text(text))
        override fun onBytes(bytes: ByteArray) = put(Frame.Binary(bytes))
        override fun onClosed(reason: String) = put(Frame.Closed(reason))

        private fun put(frame: Frame) {
            frames.trySend(frame)
        }
    }

    private companion object {
        const val OPEN_MS = 10_000L

        /** Компьютер в своей сети отвечает сразу, а вне дома ждать его незачем. */
        const val OPEN_NEAR_MS = 3_000L
        const val KNOW_MS = 15_000L
        const val GREET_MS = 5_000L
        const val STEADY_MS = 30_000L
        const val HAND_OVER_MS = 10_000L
        const val PING_MS = 15_000L
        const val SILENCE_MS = 40_000L
        const val FIRST_PAUSE_MS = 1_000L
        const val LONGEST_PAUSE_MS = 30_000L
        const val SILENT = "сервер замолчал"
        const val HTTP_DONE = 204
        const val HTTP_CONFLICT = 409
        const val HTTP_TOO_MANY = 429
        const val HTTP_UNAVAILABLE = 503
        const val BUSY_SECONDS = 5L
        const val LONGEST_BUSY_SECONDS = 60L
        val FINGERPRINT = Regex("[0-9a-f]{64}")
    }
}
