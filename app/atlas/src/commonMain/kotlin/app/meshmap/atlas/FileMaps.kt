package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.files.PickedFile
import app.meshmap.files.compress
import app.meshmap.files.loadPicture
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.TileFile
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath

/**
 * Каждая карта это папка: исходный файл без изменений, рисунки из него и `map.json` с тем, что рисовать.
 *
 * [readTiles] открывает MBTiles: для этого нужна база данных, а она у каждой системы своя.
 */
public class FileMaps(
    private val root: Path,
    private val readTiles: (Path) -> TileFile?,
    private val scope: CoroutineScope,
    private val disk: CoroutineDispatcher = Dispatchers.IO,
) : MyMaps {

    /** В файле пути относительные: папка приложения может переехать. */
    @Serializable
    private data class Card(
        val name: String,
        val addedAt: Long,
        val shown: Boolean,
        val source: String,
        /** Как в исходном файле. Сдвиг лежит отдельно, поэтому вернуться назад можно всегда. */
        val drawing: Drawing,
        val thumbnail: String? = null,
        val move: MapMove? = null,
        val opacity: Float = 1f,
        val fingerprint: String? = null,
        /** Положение и видимость повторяют серверные, пока игрок не поменял их сам. */
        val follows: Boolean = false,
    )

    private class NotAMap(val reason: AddingFailure) : Exception()

    private val json = Json { ignoreUnknownKeys = true }
    private val cards = MutableStateFlow<Map<String, Card>>(emptyMap())
    private val draftFile = root / "draft"
    private val writing = Mutex()
    private val counted = MutableStateFlow(false)
    private val building = Mutex()
    private var addingJob: Job? = null

    override val maps: StateFlow<List<MyMap>> = cards.map { all ->
        all.map { (id, card) -> card.toMap(id) }.sortedByDescending { it.addedAt }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Отпечатки всех карт. `null`, пока карты читаются или считаются: тогда ещё не известно, чего у нас нет. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val fingerprints: StateFlow<Set<String>?> = counted.flatMapLatest { known ->
        // Карты смотрим только после знака, что все прочитаны. Вместе он мог бы прийти раньше самих карт.
        if (known) cards.map { all -> all.values.mapNotNull { it.fingerprint }.toSet() } else flowOf(null)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    override val adding: MutableStateFlow<Adding?> = MutableStateFlow(null)
    override val draft: MutableStateFlow<Draft?> = MutableStateFlow(null)

    init {
        scope.launch(disk) {
            val stored = readCards()
            // Пока читали, новую карту уже могли добавить.
            cards.update { stored + it }
            cards.value.filterValues { it.fingerprint == null }.forEach { (id, card) -> count(id, card) }
            counted.value = true
        }
    }

    /** Карта из прежней версии приложения, отпечатка у неё ещё нет. */
    private fun count(id: String, card: Card) {
        val fingerprint = try {
            sourceOf(id, card).fingerprint()
        } catch (_: IOException) {
            // Файл пропал или не читается: ждать отпечаток незачем.
            return
        }
        change(id) { it.copy(fingerprint = fingerprint) }
    }

    override suspend fun add(file: PickedFile): MyMap? = receive(file, place = null, opacity = 1f, follows = false)

    /** Добавляет карту сразу с положением и видимостью. [follows]: потом они меняются вслед за сервером, см. [follow]. */
    internal suspend fun receive(file: PickedFile, place: MapMove?, opacity: Float, follows: Boolean): MyMap? = build(file.name) { folder ->
        val source = folder / "source"
        copy(file, source) { adding.value = Adding.Working(file.name, it * COPY_SHARE) }
        val extension = source.sniff() ?: throw NotAMap(AddingFailure.UnknownFormat)
        adding.value = Adding.Working(file.name, COPY_SHARE)
        val named = (folder / "source.$extension").also { files.atomicMove(source, it) }
        val context = currentCoroutineContext()
        val drawing = when (extension) {
            "kmz" -> readKmz(named, folder) { context.ensureActive() }?.drawing
            "kml" -> files.read(named) { KmlReader.read(this) }.drawing.copy(images = emptyList())
            else -> readTiles(named)?.let { Drawing(tiles = it) }
        }
        if (drawing == null || drawing.isEmpty) throw NotAMap(AddingFailure.Empty)
        val move = place.takeIf { drawing.tiles == null }
        Card(
            file.name, now(), shown = true, named.name, drawing,
            move = move, opacity = opacity.coerceIn(0f, 1f), follows = follows,
        )
    }

    override fun cancelAdding() {
        addingJob?.cancel()
        adding.value = null
    }

    override suspend fun startDraft(file: PickedFile): Boolean = withContext(disk) {
        root.makeFolder()
        try {
            copy(file, draftFile) {}
        } catch (_: IOException) {
            return@withContext false
        }
        val picture = loadPicture(draftFile.toString(), maxSide = THUMBNAIL_SIDE)
        draft.value = picture?.let { Draft(draftFile.toString(), file.name.substringBeforeLast('.'), it.width, it.height) }
        picture != null
    }

    override suspend fun saveDraft(name: String, corners: List<Place>): MyMap? = build(name) { folder ->
        val image = folder / "image-0"
        files.copy(draftFile, image)
        val source = folder / "source.kmz"
        writeKmz(source, name, image, corners)
        Card(name, now(), shown = true, source.name, Drawing(listOf(GroundImage(image.toString(), corners))))
    }?.also {
        draft.value = null
        withContext(disk) { draftFile.remove() }
    }

    override fun show(id: String, on: Boolean): Unit = change(id) { it.copy(shown = on) }

    override fun move(id: String, to: MapMove?): Unit = change(id) { card ->
        if (card.drawing.tiles != null || card.move == to) card else card.copy(move = to, follows = false)
    }

    override fun setOpacity(id: String, opacity: Float): Unit = change(id) { card ->
        val wanted = opacity.coerceIn(0f, 1f)
        if (card.opacity == wanted) card else card.copy(opacity = wanted, follows = false)
    }

    /** Карту передвинули на сервере. Ту, что игрок поправил у себя, не трогаем. */
    internal fun follow(fingerprint: String, place: MapMove?, opacity: Float) {
        cards.value.filterValues { it.follows && it.fingerprint == fingerprint }.keys.forEach { id ->
            change(id) { card ->
                if (card.follows) card.copy(move = place.takeIf { card.drawing.tiles == null }, opacity = opacity.coerceIn(0f, 1f)) else card
            }
        }
    }

    override fun delete(id: String) {
        if (id !in cards.value) return
        cards.update { it - id }
        scope.launch(disk) { writing.withLock { (root / id).remove() } }
    }

    /** Изменения идут быстрее записи, поэтому на диск каждый раз попадает самое свежее. */
    private fun change(id: String, edit: (Card) -> Card) {
        val before = cards.value
        val after = cards.updateAndGet { all -> all[id]?.let { all + (id to edit(it)) } ?: all }
        if (before == after) return
        scope.launch(disk) {
            try {
                writing.withLock { cards.value[id]?.let { save(id, it) } }
            } catch (_: IOException) {
                // Нет места. До перезапуска карта всё равно лежит так, как её положили, а прежняя запись цела.
            }
        }
    }

    /** Копия с настоящим именем: получатель увидит его, а не `source`. */
    override fun sourceOf(id: String): String? {
        val (source, name) = originalOf(id) ?: return null
        val folder = (root / "shared").apply { remove(); makeFolder() }
        val copy = folder / name.replace(Regex("""[\\/:*?"<>|]"""), "_")
        files.copy(source, copy)
        return copy.toString()
    }

    /** Сам файл карты и имя, которое увидят другие: всегда с расширением. */
    internal fun originalOf(id: String): Pair<Path, String>? {
        val card = cards.value[id] ?: return null
        val source = sourceOf(id, card)
        val ending = ".${source.name.substringAfterLast('.', "")}"
        return source to if (card.name.endsWith(ending, ignoreCase = true)) card.name else card.name + ending
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private fun sourceOf(id: String, card: Card) = root / id / card.source

    /** Готовит карту во временной папке. В списке она появляется только целиком. */
    private suspend fun build(name: String, prepare: suspend (folder: Path) -> Card): MyMap? = building.withLock { prepareIn(name, prepare) }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun prepareIn(name: String, prepare: suspend (folder: Path) -> Card): MyMap? = withContext(disk) {
        addingJob = currentCoroutineContext()[Job]
        adding.value = Adding.Working(name, 0f)
        val id = Uuid.random().toString()
        val folder = root / id
        val failure = try {
            files.createDirectories(folder)
            val card = withThumbnail(prepare(folder), folder).let { it.copy(fingerprint = sourceOf(id, it).fingerprint()) }
            save(id, card)
            cards.update { it + (id to card) }
            adding.value = null
            return@withContext card.toMap(id)
        } catch (cancelled: CancellationException) {
            folder.remove()
            adding.value = null
            throw cancelled
        } catch (error: NotAMap) {
            error.reason
        } catch (_: IOException) {
            if (freeSpace(root) < MIN_FREE_BYTES) AddingFailure.NoSpace else AddingFailure.Broken
        } catch (_: Exception) {
            // Чужой файл может быть испорчен как угодно, приложение от этого падать не должно.
            AddingFailure.Broken
        }
        folder.remove()
        adding.value = Adding.Failed(name, failure)
        null
    }

    private suspend fun copy(file: PickedFile, target: Path, onProgress: (Float) -> Unit) {
        val context = currentCoroutineContext()
        var copied = 0L
        files.write(target) {
            file.read { bytes, count ->
                write(bytes, 0, count)
                copied += count
                file.size?.takeIf { it > 0 }?.let { onProgress((copied.toFloat() / it).coerceAtMost(1f)) }
                context.isActive
            }
        }
        context.ensureActive()
    }

    private fun withThumbnail(card: Card, folder: Path): Card {
        val image = card.drawing.images.firstOrNull() ?: return card
        val small = loadPicture(image.file, THUMBNAIL_SIDE)?.compress(maxBytes = 200_000) ?: return card
        files.write(folder / THUMBNAIL) { write(small) }
        return card.copy(thumbnail = THUMBNAIL)
    }

    /** Сначала пишем рядом, потом подменяем: если приложение закроют посреди записи, карта не пропадёт. */
    private fun save(id: String, card: Card) {
        val folder = root / id
        val stored = card.copy(drawing = card.drawing.mapFiles { it.toPath().name })
        val fresh = folder / "$CARD.new"
        files.write(fresh) { writeUtf8(json.encodeToString(Card.serializer(), stored)) }
        files.atomicMove(fresh, folder / CARD)
    }

    private fun readCards(): Map<String, Card> = files.listOrNull(root).orEmpty().mapNotNull { folder ->
        val file = (folder / CARD).takeIf { it.isFile } ?: return@mapNotNull null
        try {
            val card = json.decodeFromString(Card.serializer(), files.read(file) { readUtf8() })
            folder.name to card.copy(drawing = card.drawing.mapFiles { (folder / it).toString() })
        } catch (_: IllegalArgumentException) {
            null
        }
    }.toMap()

    private fun Drawing.mapFiles(change: (String) -> String) =
        copy(images = images.map { it.copy(file = change(it.file)) }, tiles = tiles?.let { it.copy(file = change(it.file)) })

    private fun Card.toMap(id: String) = MyMap(
        id, name, addedAt, shown,
        drawing = move?.applyTo(drawing) ?: drawing,
        thumbnail = thumbnail?.let { (root / id / it).toString() },
        original = drawing,
        move = move,
        opacity = opacity,
        fingerprint = fingerprint,
    )

    /** Имени файла не верим: смотрим на первые байты. */
    private fun Path.sniff(): String? {
        val head = files.read(this) { if (request(HEAD_BYTES)) readByteArray(HEAD_BYTES) else readByteArray() }
        val text = head.decodeToString().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return when {
            text.startsWith("PK") -> "kmz"
            text.startsWith("SQLite format 3") -> "mbtiles"
            text.startsWith("<") && (text.contains("<kml") || text.startsWith("<?xml")) -> "kml"
            else -> null
        }
    }

    private companion object {
        const val CARD = "map.json"
        const val THUMBNAIL = "thumbnail"
        const val THUMBNAIL_SIDE = 256

        /** Какую часть полоски занимает само копирование. */
        const val COPY_SHARE = 0.8f
        const val HEAD_BYTES = 512L
        const val MIN_FREE_BYTES = 10L * 1024 * 1024
    }
}
