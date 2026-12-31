package app.meshmap.atlas

import app.meshmap.engine.Event
import app.meshmap.engine.Game
import app.meshmap.engine.MapOffer
import app.meshmap.engine.OfferState
import app.meshmap.engine.Refusal
import app.meshmap.files.PickedFile
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import app.meshmap.journal.warn
import app.meshmap.server.MapServer
import app.meshmap.server.ServerBusy
import app.meshmap.server.ServerFile
import app.meshmap.server.ServerStatus
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.IOException
import okio.Path

/**
 * Приносит карты с сервера и от бойцов и кладёт их к своим.
 *
 * С сервера качает само, по Bluetooth качает ядро. Недокачанное лежит в папке [root] под отпечатком карты,
 * поэтому после обрыва, смены кода отряда или сервера загрузка продолжается, а не начинается заново.
 */
public class MapCourier(
    private val root: Path,
    private val server: MapServer,
    private val myMaps: FileMaps,
    game: Flow<Game?>,
    private val request: suspend (Event.Command) -> Refusal?,
    private val journal: Journal,
    private val scope: CoroutineScope,
    private val retryMs: Long = 5_000,
) : IncomingMaps {

    /** Загрузка, о которой ядро не знает. */
    private data class Work(
        val map: IncomingMap,
        /** Файл уже здесь и добавляется к своим: его ход показывает [MyMaps.adding]. */
        val adding: Boolean = false,
    )

    private val game: StateFlow<Game?> = game.stateIn(scope, SharingStarted.Eagerly, null)
    private val works = MutableStateFlow<Map<String, Work>>(emptyMap())
    private val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    private val postponed = MutableStateFlow<Set<String>>(emptySet())

    /** Карты с сервера качаем по одной. */
    private val line = Mutex()
    private val meter = SpeedMeter()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val maps: StateFlow<List<IncomingMap>> =
        combine(myMaps.fingerprints, server.files, this.game, works) { mine, files, game, works ->
            if (mine == null) emptyList() else listed(files, game?.offers.orEmpty(), works).filter { it.id !in mine }
        }.transformLatest { maps ->
            emit(meter.measure(maps))
            // Если загрузка встала, новостей о ней нет, а скорость должна упасть.
            while (maps.any { it.state is IncomingState.Loading }) {
                delay(1_000)
                emit(meter.measure(maps))
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val question: StateFlow<MapQuestion?> =
        combine(myMaps.fingerprints, this.game, works, postponed, onlineFiles()) { mine, game, works, postponed, ready ->
            val offer = game?.offers?.find { it.state == OfferState.Offered && it.map !in works && it.map !in postponed }
            if (mine == null || offer == null || offer.map in mine) {
                null
            } else {
                val author = game.players.find { it.id == offer.author }?.callsign
                MapQuestion(offer.map, offer.name, offer.bytes, author, fromServer = offer.map in ready)
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private val online get() = server.status.value?.phase == ServerStatus.Phase.Online

    init {
        scope.launch(Dispatchers.IO) { cleanUp() }
        scope.launch {
            combine(myMaps.fingerprints, this@MapCourier.game, works, ::Triple).collect { (mine, game, works) ->
                if (mine != null) game?.offers.orEmpty().filter { it.map !in works }.forEach { settle(it, mine) }
            }
        }
        scope.launch {
            combine(myMaps.fingerprints, server.files) { _, files -> files }.collect { files ->
                files.forEach { myMaps.follow(it.id, it.place?.toMove(), it.opacity) }
            }
        }
    }

    // --- Просьбы игрока

    override fun download(id: String) {
        val file = onServer(id)
        val offer = offered(id)
        postpone(id)
        when {
            offer?.state == OfferState.Loading -> Unit
            offer?.state == OfferState.Done -> start(id) { take(offer) }
            // С сервера быстрее, и бойцу не надо стоять рядом.
            file != null && (online || offer == null) -> start(id) { fetch(file) }
            offer != null -> start(id) { accept(offer) }
        }
    }

    override fun cancel(id: String) {
        jobs.value[id]?.cancel()
        // Предложение, на которое ещё не ответили, отмена загрузки с сервера не трогает.
        val fromSquad = offered(id).let { it != null && it.state != OfferState.Offered }
        scope.launch(Dispatchers.IO) {
            if (fromSquad) forget(id)
            works.update { it - id }
        }
    }

    override fun decline(id: String) {
        postpone(id)
        scope.launch(Dispatchers.IO) { forget(id) }
    }

    override fun postpone(id: String): Unit = postponed.update { it + id }

    override suspend fun share(map: MyMap): Sharing {
        val near = game.value?.others.orEmpty().count { it.link != null }
        if (near == 0) return Sharing.NobodyNear
        val (file, name) = myMaps.originalOf(map.id) ?: return Sharing.Unreadable
        val refusal = request(Event.ShareMap(file.toString(), name, map.move?.toPlace(), map.opacity.toDouble()))
        if (refusal == null) {
            journal.info(Part.Maps, "map_shared", "Карта предложена отряду", "bytes" to file.length, "near" to near)
        } else {
            journal.warn(Part.Maps, "map_not_shared", "Предложить карту отряду не вышло", "bytes" to file.length, "reason" to refusal)
        }
        return when (refusal) {
            null -> Sharing.Sent
            Refusal.MapTooBig -> Sharing.TooBig
            else -> Sharing.Unreadable
        }
    }

    // --- Загрузка

    /** [work] возвращает, на чём остановился, или `null`, если говорить больше не о чем. */
    private fun start(id: String, work: suspend () -> IncomingState?) {
        while (true) {
            val known = jobs.value
            val before = known[id]
            // Новая работа до запуска ещё не активна, но место уже заняла.
            if (before != null && !before.isCompleted && !before.isCancelled) return
            val job = scope.launch(Dispatchers.IO, CoroutineStart.LAZY) {
                // Отменённая загрузка могла ещё не отпустить файл.
                before?.join()
                val stopped = work()
                currentCoroutineContext().ensureActive()
                works.update { all ->
                    val map = all[id]?.map
                    if (stopped == null || map == null) all - id else all + (id to Work(map.copy(state = stopped)))
                }
            }
            if (jobs.compareAndSet(known, known + (id to job))) {
                job.invokeOnCompletion { error -> if (error != null && jobs.value[id] === job) works.update { it - id } }
                job.start()
                return
            }
            job.cancel()
        }
    }

    private fun show(map: IncomingMap, state: IncomingState) = works.update { it + (map.id to Work(map.copy(state = state))) }

    private suspend fun fetch(file: ServerFile): IncomingState? {
        val map = IncomingMap(file.id, file.name, file.bytes, onServer = true)
        show(map, IncomingState.Queued)
        return line.withLock {
            val part = root / (file.id + FROM_SERVER)
            root.makeFolder()
            fetchInto(part, file, map) ?: add(map, part, file.place?.toMove(), file.opacity, follows = true)
        }
    }

    /** `null`: файл целый и лежит в [part]. */
    private suspend fun fetchInto(part: Path, file: ServerFile, map: IncomingMap): IncomingState? {
        fun progress(bytes: Long) = show(map, IncomingState.Loading(bytes.toFloat() / file.bytes))
        var failures = 0
        while (true) {
            // Потом понадобится ещё столько же: карта копируется к своим.
            if (!hasRoom(file.bytes * 2 - part.length)) return noSpace(file.bytes)
            if (!online) show(map, IncomingState.NoLink)
            if (!serverAppears()) return IncomingState.Failed
            val had = part.length
            progress(had)
            try {
                server.download(file, part, ::progress)
                if (part.fingerprint() == file.id) return null
                part.remove()
                throw IOException("Отпечаток не совпал")
            } catch (busy: ServerBusy) {
                currentCoroutineContext().ensureActive()
                delay(busy.waitMs)
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                failures = if (part.length > had) 1 else failures + 1
                journal.warn(
                    Part.Maps, "map_failed", "Карта с сервера не докачалась",
                    "reason" to error::class.simpleName, "attempt" to failures, "ready" to part.length, "bytes" to file.bytes,
                )
                if (failures == ATTEMPTS) return IncomingState.Failed
                delay(retryMs * failures)
            }
        }
    }

    /** Ждёт связи с сервером. `false`, если сервер у отряда убрали. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun serverAppears(): Boolean = server.status.transformLatest { status ->
        if (status == null) {
            // Пустым состояние бывает и на миг, пока соединение начинается заново.
            delay(retryMs)
            emit(false)
        } else if (status.phase == ServerStatus.Phase.Online) {
            emit(true)
        }
    }.first()

    private suspend fun accept(offer: MapOffer): IncomingState? {
        show(offer.toMap(), IncomingState.Loading(offer.progress.toFloat()))
        root.makeFolder()
        if (!hasRoom(offer.bytes * 2)) return noSpace(offer.bytes)
        val refusal = request(Event.AcceptMap(offer.map, fromSquad(offer.map).toString())) ?: return null
        journal.warn(Part.Maps, "map_failed", "Карту от бойца не начать качать", "reason" to refusal)
        return IncomingState.Failed
    }

    /** Ядро докачало карту от бойца. */
    private suspend fun take(offer: MapOffer): IncomingState? {
        val file = fromSquad(offer.map)
        val map = offer.toMap()
        try {
            val stopped = if (file.isFile) add(map, file, offer.place?.toMove(), offer.opacity.toFloat(), follows = false) else null
            if (stopped != null) return stopped
        } catch (cancelled: CancellationException) {
            // Игрок отменил саму подготовку карты, эта работа при этом не отменена.
            currentCoroutineContext().ensureActive()
            forget(offer.map)
            throw cancelled
        }
        forget(offer.map)
        return null
    }

    /** Кладёт готовый файл к своим картам. Почему он не подошёл, скажет [MyMaps.adding]. */
    private suspend fun add(map: IncomingMap, file: Path, place: MapMove?, opacity: Float, follows: Boolean): IncomingState? {
        works.update { it + (map.id to Work(map, adding = true)) }
        val added = myMaps.receive(Received(map.name, file), place, opacity, follows)
        if (added == null && (myMaps.adding.value as? Adding.Failed)?.reason == AddingFailure.NoSpace) {
            myMaps.cancelAdding()
            return noSpace(map.bytes)
        }
        file.remove()
        journal.info(
            Part.Maps, "map_received", "Карта получена",
            "from" to if (map.onServer) "сервер" else "боец", "bytes" to map.bytes, "added" to (added != null),
        )
        return null
    }

    /** Карту, которая уже есть, молча отклоняем, а докачанную забираем. */
    private suspend fun settle(offer: MapOffer, mine: Set<String>) {
        if (offer.map in mine) {
            forget(offer.map)
            if (offer.state == OfferState.Offered) journal.info(Part.Maps, "map_known", "Присланная карта уже есть", "bytes" to offer.bytes)
        } else if (offer.state == OfferState.Done) {
            start(offer.map) { take(offer) }
        }
    }

    private suspend fun forget(id: String) {
        request(Event.DeclineMap(id))
        fromSquad(id).remove()
    }

    private fun noSpace(bytes: Long): IncomingState {
        journal.warn(Part.Maps, "map_no_space", "Для карты не хватает места", "bytes" to bytes)
        return IncomingState.NoSpace
    }

    // --- Что сейчас есть

    /** Что сервер отдаст прямо сейчас. */
    private fun onlineFiles(): Flow<Set<String>> = combine(server.files, server.status) { files, _ ->
        if (online) files.map { it.id }.toSet() else emptySet()
    }.distinctUntilChanged()

    private fun onServer(id: String) = server.files.value.find { it.id == id }

    private fun offered(id: String) = game.value?.offers?.find { it.map == id }

    private fun fromSquad(id: String) = root / (id + FROM_SQUAD)

    private fun MapOffer.toMap() = IncomingMap(map, name, bytes, onServer = false)

    private fun hasRoom(bytes: Long) = freeSpace(root) > bytes + SPARE_BYTES

    /** Сначала карты сервера, потом от бойцов. То, что качается, важнее того, что можно скачать. */
    private fun listed(files: List<ServerFile>, offers: List<MapOffer>, works: Map<String, Work>): List<IncomingMap> {
        val rows = LinkedHashMap<String, IncomingMap>()
        files.forEach { rows[it.id] = IncomingMap(it.id, it.name, it.bytes, onServer = true) }
        offers.forEach { offer ->
            when (offer.state) {
                OfferState.Offered -> if (offer.map !in rows) rows[offer.map] = offer.toMap()
                OfferState.Loading -> rows[offer.map] = offer.toMap().copy(state = IncomingState.Loading(offer.progress.toFloat()))
                OfferState.Failed -> rows[offer.map] = offer.toMap().copy(state = IncomingState.Failed)
                // Её вот-вот заберёт settle.
                OfferState.Done -> rows.remove(offer.map)
            }
        }
        works.forEach { (id, work) ->
            val stopped = work.map.state == IncomingState.Failed || work.map.state == IncomingState.NoSpace
            when {
                work.adding -> rows.remove(id)
                // Продолжать неоткуда: карту на сервере выключили или боец её больше не предлагает.
                stopped && files.none { it.id == id } && offers.none { it.map == id } -> Unit
                else -> rows[id] = work.map
            }
        }
        return rows.values.toList()
    }

    /** Недокачанное, к которому давно не возвращались, и файлы прежних версий приложения. */
    private fun cleanUp() {
        val old = Clock.System.now().toEpochMilliseconds() - KEEP_MS
        files.listOrNull(root).orEmpty()
            .filter { (files.metadataOrNull(it)?.lastModifiedAtMillis ?: 0) < old || !(it.name.endsWith(FROM_SERVER) || it.name.endsWith(FROM_SQUAD)) }
            .forEach { it.remove() }
    }

    private class Received(override val name: String, private val file: Path) : PickedFile {
        override val size: Long = file.length

        override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) = files.read(file) {
            val buffer = ByteArray(BUFFER_BYTES)
            do {
                val count = read(buffer)
            } while (count >= 0 && onChunk(buffer, count))
        }
    }

    private companion object {
        const val FROM_SERVER = ".part"
        const val FROM_SQUAD = ".near"
        const val BUFFER_BYTES = 8 * 1024
        const val ATTEMPTS = 5
        const val SPARE_BYTES = 20L * 1024 * 1024
        const val KEEP_MS = 14L * 24 * 60 * 60 * 1000
    }
}
