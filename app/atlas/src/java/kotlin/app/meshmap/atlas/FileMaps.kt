package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.files.PickedFile
import app.meshmap.files.compress
import app.meshmap.files.loadPicture
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.TileFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

/**
 * Каждая карта это папка: исходный файл без изменений, рисунки из него и `map.json` с тем, что рисовать.
 *
 * [readTiles] открывает MBTiles: для этого нужна база данных, а она у каждой системы своя.
 */
public class FileMaps(
    private val root: File,
    private val readTiles: (File) -> TileFile?,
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
    private val draftFile = File(root, "draft")
    private val writing = Mutex()
    private val counted = MutableStateFlow(false)
    private val building = Mutex()
    private var addingJob: Job? = null

    override val maps: StateFlow<List<MyMap>> = cards.map { all ->
        all.map { (id, card) -> card.toMap(id) }.sortedByDescending { it.addedAt }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Отпечатки всех карт. `null`, пока карты читаются или считаются: тогда ещё не известно, чего у нас нет. */
    internal val fingerprints: StateFlow<Set<String>?> = combine(cards, counted) { all, counted ->
        if (counted) all.values.mapNotNull { it.fingerprint }.toSet() else null
    }.stateIn(scope, SharingStarted.Eagerly, null)

    override val adding: MutableStateFlow<Adding?> = MutableStateFlow(null)
    override val draft: MutableStateFlow<Draft?> = MutableStateFlow(null)

    init {
        scope.launch(disk) {
            cards.value = readCards()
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
        val source = File(folder, "source")
        copy(file, source) { adding.value = Adding.Working(file.name, it * COPY_SHARE) }
        val extension = source.sniff() ?: throw NotAMap(AddingFailure.UnknownFormat)
        adding.value = Adding.Working(file.name, COPY_SHARE)
        val named = File(folder, "source.$extension").also(source::renameTo)
        val context = currentCoroutineContext()
        val drawing = when (extension) {
            "kmz" -> readKmz(named, folder) { context.ensureActive() }?.drawing
            "kml" -> named.inputStream().use(KmlReader::read).drawing.copy(images = emptyList())
            else -> readTiles(named)?.let { Drawing(tiles = it) }
        }
        if (drawing == null || drawing.isEmpty) throw NotAMap(AddingFailure.Empty)
        val move = place.takeIf { drawing.tiles == null }
        Card(
            file.name, System.currentTimeMillis(), shown = true, named.name, drawing,
            move = move, opacity = opacity.coerceIn(0f, 1f), follows = follows,
        )
    }

    override fun cancelAdding() {
        addingJob?.cancel()
        adding.value = null
    }

    override suspend fun startDraft(file: PickedFile): Boolean = withContext(disk) {
        root.mkdirs()
        try {
            copy(file, draftFile) {}
        } catch (_: IOException) {
            return@withContext false
        }
        val picture = loadPicture(draftFile.path, maxSide = THUMBNAIL_SIDE)
        draft.value = picture?.let { Draft(draftFile.path, file.name.substringBeforeLast('.'), it.width, it.height) }
        picture != null
    }

    override suspend fun saveDraft(name: String, corners: List<Place>): MyMap? = build(name) { folder ->
        val image = File(folder, "image-0")
        draftFile.copyTo(image)
        val source = File(folder, "source.kmz")
        writeKmz(source, name, image, corners)
        Card(name, System.currentTimeMillis(), shown = true, source.name, Drawing(listOf(GroundImage(image.path, corners))))
    }?.also {
        draft.value = null
        withContext(disk) { draftFile.delete() }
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
        scope.launch(disk) { writing.withLock { File(root, id).deleteRecursively() } }
    }

    /** Изменения идут быстрее записи, поэтому на диск каждый раз попадает самое свежее. */
    private fun change(id: String, edit: (Card) -> Card) {
        val before = cards.value
        val after = cards.updateAndGet { all -> all[id]?.let { all + (id to edit(it)) } ?: all }
        if (before == after) return
        scope.launch(disk) { writing.withLock { cards.value[id]?.let { save(id, it) } } }
    }

    /** Копия с настоящим именем: получатель увидит его, а не `source`. */
    override fun sourceOf(id: String): String? {
        val (source, name) = originalOf(id) ?: return null
        val folder = File(root, "shared").apply { deleteRecursively(); mkdirs() }
        return source.copyTo(File(folder, name.replace(Regex("""[\\/:*?"<>|]"""), "_")), overwrite = true).path
    }

    /** Сам файл карты и имя, которое увидят другие: всегда с расширением. */
    internal fun originalOf(id: String): Pair<File, String>? {
        val card = cards.value[id] ?: return null
        val source = sourceOf(id, card)
        val ending = ".${source.extension}"
        return source to if (card.name.endsWith(ending, ignoreCase = true)) card.name else card.name + ending
    }

    private fun sourceOf(id: String, card: Card) = File(File(root, id), card.source)

    /** Готовит карту во временной папке. В списке она появляется только целиком. */
    private suspend fun build(name: String, prepare: suspend (folder: File) -> Card): MyMap? = building.withLock { prepareIn(name, prepare) }

    private suspend fun prepareIn(name: String, prepare: suspend (folder: File) -> Card): MyMap? = withContext(disk) {
        addingJob = currentCoroutineContext()[Job]
        adding.value = Adding.Working(name, 0f)
        val id = UUID.randomUUID().toString()
        val folder = File(root, id)
        val failure = try {
            if (!folder.mkdirs()) throw IOException("Папка не создаётся")
            val card = withThumbnail(prepare(folder), folder).let { it.copy(fingerprint = sourceOf(id, it).fingerprint()) }
            save(id, card)
            cards.update { it + (id to card) }
            adding.value = null
            return@withContext card.toMap(id)
        } catch (cancelled: CancellationException) {
            folder.deleteRecursively()
            adding.value = null
            throw cancelled
        } catch (error: NotAMap) {
            error.reason
        } catch (_: IOException) {
            if (root.usableSpace < MIN_FREE_BYTES) AddingFailure.NoSpace else AddingFailure.Broken
        } catch (_: Exception) {
            // Чужой файл может быть испорчен как угодно, приложение от этого падать не должно.
            AddingFailure.Broken
        }
        folder.deleteRecursively()
        adding.value = Adding.Failed(name, failure)
        null
    }

    private suspend fun copy(file: PickedFile, target: File, onProgress: (Float) -> Unit) {
        val context = currentCoroutineContext()
        var copied = 0L
        target.outputStream().use { output ->
            file.read { bytes, count ->
                output.write(bytes, 0, count)
                copied += count
                file.size?.takeIf { it > 0 }?.let { onProgress((copied.toFloat() / it).coerceAtMost(1f)) }
                context.isActive
            }
        }
        context.ensureActive()
    }

    private fun withThumbnail(card: Card, folder: File): Card {
        val image = card.drawing.images.firstOrNull() ?: return card
        val small = loadPicture(image.file, THUMBNAIL_SIDE)?.compress(maxBytes = 200_000) ?: return card
        File(folder, THUMBNAIL).writeBytes(small)
        return card.copy(thumbnail = THUMBNAIL)
    }

    /** Сначала пишем рядом, потом подменяем: если приложение закроют посреди записи, карта не пропадёт. */
    private fun save(id: String, card: Card) {
        val folder = File(root, id)
        val stored = card.copy(drawing = card.drawing.mapFiles { File(it).name })
        val fresh = File(folder, "$CARD.new").apply { writeText(json.encodeToString(Card.serializer(), stored)) }
        Files.move(fresh.toPath(), File(folder, CARD).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun readCards(): Map<String, Card> = root.listFiles().orEmpty().mapNotNull { folder ->
        val file = File(folder, CARD).takeIf { it.isFile } ?: return@mapNotNull null
        try {
            val card = json.decodeFromString(Card.serializer(), file.readText())
            folder.name to card.copy(drawing = card.drawing.mapFiles { File(folder, it).path })
        } catch (_: IllegalArgumentException) {
            null
        }
    }.toMap()

    private fun Drawing.mapFiles(change: (String) -> String) =
        copy(images = images.map { it.copy(file = change(it.file)) }, tiles = tiles?.let { it.copy(file = change(it.file)) })

    private fun Card.toMap(id: String) = MyMap(
        id, name, addedAt, shown,
        drawing = move?.applyTo(drawing) ?: drawing,
        thumbnail = thumbnail?.let { File(File(root, id), it).path },
        original = drawing,
        move = move,
        opacity = opacity,
        fingerprint = fingerprint,
    )

    /** Имени файла не верим: смотрим на первые байты. */
    private fun File.sniff(): String? {
        val head = inputStream().use { input -> ByteArray(512).let { it.copyOf(input.read(it).coerceAtLeast(0)) } }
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
        const val MIN_FREE_BYTES = 10L * 1024 * 1024
    }
}
