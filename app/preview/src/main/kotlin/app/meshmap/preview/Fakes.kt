package app.meshmap.preview

import androidx.compose.ui.graphics.Canvas
import app.meshmap.design.UnitColor
import app.meshmap.design.VitalsSign
import app.meshmap.engine.Paint
import app.meshmap.engine.Track
import app.meshmap.markers.Choice
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.meshmap.atlas.Adding
import app.meshmap.atlas.Draft
import app.meshmap.atlas.FoundPlace
import app.meshmap.atlas.MapMove
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.atlas.OfflineRegion
import app.meshmap.atlas.PlaceSearch
import app.meshmap.atlas.RegionSize
import app.meshmap.atlas.RegionState
import app.meshmap.atlas.SearchResult
import app.meshmap.atlas.ViewedTiles
import app.meshmap.design.title
import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.Game
import app.meshmap.engine.GameCard
import app.meshmap.engine.LinkState
import app.meshmap.engine.Marker
import app.meshmap.engine.MarkerKind
import app.meshmap.engine.Place
import app.meshmap.engine.Player
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.engine.TrackCard
import app.meshmap.engine.TrackPoint
import app.meshmap.engine.TrailPiece
import app.meshmap.engine.Vitals
import app.meshmap.files.PickedFile
import app.meshmap.files.compress
import app.meshmap.geo.Area
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.MarkerKits
import app.meshmap.markers.SharedMarker
import app.meshmap.session.GameSession
import app.meshmap.session.GpsStatus
import app.meshmap.server.ServerStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import app.meshmap.session.ServerRefusal
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Игра без ядра и железа: показывает то, что дали. */
class FakeSession(
    snapshot: Snapshot,
    radio: RadioStatus = RadioStatus.Ready,
    gps: GpsStatus = GpsStatus.Found(satellites = 14, accuracy = 5.0),
    self: SelfPlace? = SelfPlace(HOME, 5.0, live = true),
    server: ServerStatus? = null,
) : GameSession {
    override val snapshot: StateFlow<Snapshot?> = MutableStateFlow(snapshot)
    override val radio: StateFlow<RadioStatus> = MutableStateFlow(radio)
    override val gps: StateFlow<GpsStatus> = MutableStateFlow(gps)
    override val self: StateFlow<SelfPlace?> = MutableStateFlow(self)
    override val heading = MutableStateFlow<Double?>(40.0)

    /** Сказал ли экран, что на карту смотрят. */
    var watched = false
        private set

    override val server: StateFlow<ServerStatus?> = MutableStateFlow(server)
    override suspend fun request(command: Event.Command): Refusal? = null
    override suspend fun track(id: Long): Track = track
    override suspend fun picture(id: String): ByteArray = samplePicture
    override suspend fun readCode(code: String): CodeContent? = null
    override suspend fun connectServer(link: String): ServerRefusal? = null
    override fun retryServer() = Unit
    override fun turnOff() = Unit
    override fun setWatched(watched: Boolean) {
        this.watched = watched
    }

    override fun refreshDevices() = Unit
}

/** Что показало бы ядро. */
fun snapshot(game: Game?, buttons: List<Vitals> = standard) = Snapshot("Ворон", buttons, game = game)

class MemoryStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

/** Выдуманное место посреди моря. */
private val HOME = Place(0.0, 0.0)
private const val METER = 1 / 111_320.0
private const val MINUTE = 60_000L
private const val ME = 1L

val now: Long = System.currentTimeMillis()

/** Чуть позже: за время съёмки места бойцов не должны устареть. */
private val soon = now + 10 * MINUTE

internal fun at(east: Int, north: Int) = Place(HOME.lat + north * METER, HOME.lon + east * METER)

val standard = listOf(Vitals.Alive, Vitals.Wounded, Vitals.Dead)
val rest = Vitals(3, "Отдых", VitalsSign.Tent.ordinal, UnitColor.Brown.paint)

/** Три обычные кнопки состояния и свои. */
val manyButtons = standard + listOf(
    rest,
    Vitals(4, "На базе", VitalsSign.Home.ordinal, UnitColor.Blue.paint),
    Vitals(5, "За водой", VitalsSign.Drop.ordinal, UnitColor.Azure.paint),
    Vitals(6, "Ремонт", VitalsSign.Key.ordinal, UnitColor.Yellow.paint),
    Vitals(7, "Нет заряда", VitalsSign.Battery.ordinal, UnitColor.Pink.paint),
)

private val squad = listOf(
    Player(ME, "Ворон", vitals = Vitals.Alive, place = HOME, course = 40.0, placeAt = soon, lastHeard = now),
    Player(2, "Кедр", color = UnitColor.Pink.paint, vitals = Vitals.Alive, place = at(-160, 210), course = 90.0, placeAt = soon, lastHeard = now, link = LinkState.Good, byBluetooth = soon,
        trailOn = true, trail = listOf(TrailPiece(Vitals.ALIVE, points = listOf(at(-300, 60), at(-240, 90), at(-200, 180), at(-160, 210))))),
    Player(3, "Лис", color = UnitColor.Azure.paint, vitals = Vitals.Wounded, vitalsSince = now - 4 * MINUTE, place = at(120, 260), course = 0.0, placeAt = soon,
        lastHeard = now, link = LinkState.Weak, byBluetooth = soon),
    Player(4, "Бор", color = UnitColor.Violet.paint, vitals = Vitals.Dead, vitalsSince = now - 11 * MINUTE, place = at(-90, -150), course = 0.0, placeAt = soon,
        lastHeard = now - MINUTE, byBluetooth = soon),
    Player(5, "Гром", color = UnitColor.Blue.paint, vitals = Vitals.Alive, place = at(210, -60), course = 200.0, placeAt = now - 9 * MINUTE, lastHeard = now - 9 * MINUTE),
    Player(6, "Очень длинный позывной", color = Paint.Own(0x7E9A2A), vitals = rest, vitalsSince = now - 4 * MINUTE, place = at(60, 420), course = null, placeAt = soon, lastHeard = now, byServer = soon),
    Player(7, null, vitals = Vitals.Alive, lastHeard = now - 65 * MINUTE),
)

private val markers = listOf(
    Marker(ME, 0, MarkerKind.Rally, null, null, at(20, 130), "Ворон", now + 9 * MINUTE),
    Marker(3, 1, null, "Штаб", "sample", at(170, 100), "Лис", now + 14 * MINUTE),
    Marker(2, 0, MarkerKind.Mortar, null, null, at(-200, -40), "Кедр", now + MINUTE),
)

private const val CODE = "MM1:Zm9vYmFyYmF6cXV4Zm9vYmFyYmF6cXV4Zm9vYmFyYmF6cXV4Zm9vYmFyYmF6cXV4Zm9vYmFyYmF6"

val game = Game(10, "Отряд Северный", solo = false, CODE, me = ME, captain = ME, players = squad, markers = markers)

val crowd = game.copy(
    name = "Сводный отряд быстрого реагирования номер семь",
    captain = 20,
    players = squad + (8L..40L).map {
        Player(it, "Боец $it", Paint.Ready(it.toInt()), vitals = standard[(it % 3).toInt()], vitalsSince = now,
            place = at((it * 17 % 300 - 150).toInt(), (it * 41 % 600 - 300).toInt()), course = it * 30.0, placeAt = soon, lastHeard = now,
            link = LinkState.Good.takeIf { _ -> it % 4 == 0L })
    },
)

/** Бойцы всех цветов вокруг меня, некоторые вплотную. */
val palette = game.copy(
    players = squad.take(1) + UnitColor.entries.map { color ->
        val turn = color.ordinal * 24.0
        val far = 45 + color.ordinal % 3 * 85
        Player(100L + color.ordinal, color.title, color.paint, vitals = Vitals.Alive, course = turn.takeIf { color.ordinal % 5 != 4 },
            place = at((sin(Math.toRadians(turn)) * far).toInt(), (cos(Math.toRadians(turn)) * far).toInt()),
            placeAt = if (color.ordinal % 7 == 6) now - 9 * MINUTE else soon, lastHeard = now,
            trailOn = true, trail = listOf(TrailPiece(Vitals.ALIVE, points = listOf(at((sin(Math.toRadians(turn)) * far * 1.4).toInt(), (cos(Math.toRadians(turn)) * far * 1.4).toInt())))))
    },
    markers = emptyList(),
)

val solo = Game(11, "", solo = true, "", me = ME, players = squad.take(1), markers = emptyList())

val games = listOf(
    GameCard(10, "Отряд Северный", now - 30 * MINUTE, now, canResume = true),
    GameCard(12, "Сводный отряд быстрого реагирования номер семь", now - 26 * 60 * MINUTE, now, canResume = false),
)

/** У телефона есть карта через полосу, между ними сетка. */
object PartOfMap : Coverage {
    override val changes = MutableStateFlow(0)
    override fun has(source: TileSource, tile: TileId) = tile.x % 2 == 0
}

object FakeKits : MarkerKits {
    private val own = listOf("Штаб", "Вода", "Мост", "Вышка").map { Choice.Own(it, it) }
    override val kit = MutableStateFlow(MarkerKit(MarkerKit.Default.wheel.dropLast(1) + own.first(), MarkerKit.Default.wheel.takeLast(1) + own.drop(1)))
    override val opened = MutableStateFlow(own.map { SharedMarker(it.title, samplePicture) })
    override fun picture(id: String) = samplePicture
    override fun save(kit: MarkerKit) = Unit
    override suspend fun add(title: String, picture: ByteArray) = Unit
    override suspend fun export(markers: List<Choice.Own>) = ""
    override suspend fun open(file: PickedFile) = true
}

/** Поле с озером и дорогой: похоже на карту полигона. */
val samplePicture: ByteArray by lazy {
    val image = ImageBitmap(400, 280)
    val canvas = Canvas(image)
    fun paint(color: Long) = androidx.compose.ui.graphics.Paint().apply { this.color = Color(color) }
    canvas.drawRect(0f, 0f, 400f, 280f, paint(0xFF8A9A5B))
    canvas.drawCircle(Offset(320f, 80f), 60f, paint(0xFF7FA3B5))
    canvas.drawRect(120f, 0f, 134f, 280f, paint(0xFFC99C66))
    checkNotNull(image.compress(100_000))
}

private val pictureFile: String by lazy {
    File.createTempFile("meshmap", ".webp").apply { deleteOnExit(); writeBytes(samplePicture) }.path
}

private val overlay by lazy {
    Drawing(listOf(GroundImage(pictureFile, listOf(at(-330, 200), at(-30, 260), at(10, 60), at(-290, 0)))))
}

private val myMaps by lazy {
    listOf("Полигон.kmz", "Озеро.kmz", "очень длинное название карты полигона с датой.kmz").mapIndexed { index, name ->
        MyMap("$index", name, now - index * 40 * 24 * 60 * MINUTE, shown = index == 0, overlay, pictureFile)
    }
}

/** Карта из картинки, зоны, линии и подписей. */
val linesMap by lazy {
    val lines = Drawing(
        images = overlay.images,
        strokes = listOf(Polyline(listOf(at(-330, -40), at(-100, 90), at(60, 240)), color = 0xFFFF5252, width = 4f)),
        areas = listOf(Area(listOf(at(-60, -30), at(60, -30), at(80, 90), at(-40, 70)), fill = 0x5500E5FF, line = 0xFF00E5FF)),
        pins = listOf(Pin(at(-250, 160), "Штаб"), Pin(at(20, 20), "Мертвяк")),
    )
    MyMap("lines", "lines.kmz", now, shown = true, lines, thumbnail = null)
}

class FakeMaps(adding: Adding? = null, own: List<MyMap> = myMaps) : MyMaps {
    override val maps = MutableStateFlow(own)
    override val adding = MutableStateFlow(adding)
    override val draft = MutableStateFlow(Draft(pictureFile, "ozero_zima", 400, 280))
    override suspend fun add(file: PickedFile): MyMap? = null
    override fun cancelAdding() = Unit
    override suspend fun startDraft(file: PickedFile) = true
    override suspend fun saveDraft(name: String, corners: List<Place>): MyMap? = null
    override fun show(id: String, on: Boolean) = Unit
    override fun move(id: String, to: MapMove?) = Unit
    override fun setOpacity(id: String, opacity: Float) = Unit
    override fun delete(id: String) = Unit
    override fun sourceOf(id: String): String? = null
}

object NoFile : PickedFile {
    override val name = "ozero_zima.jpg"
    override val size: Long? = null
    override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) = Unit
}

object FakeOffline : OfflineMaps {
    private const val MB = 1_048_576L
    private val box = Bounds(-0.02, -0.02, 0.02, 0.02)
    override val regions = MutableStateFlow(
        listOf(
            OfflineRegion(1, "Приозерск", box, now, 0, RegionState.Loading(0.4f, 12 * MB, 30 * MB)),
            OfflineRegion(2, "Лодейное Поле", box, now, 0, RegionState.WaitingForInternet(0.4f)),
            OfflineRegion(3, "Кавголово", box, now, 0, RegionState.NoSpace),
            OfflineRegion(4, "Выборг", box, now, 38 * MB, RegionState.Ready),
        ),
    )
    override val viewed = MutableStateFlow(ViewedTiles(saving = true, 86 * MB))
    override fun sizeOf(bounds: Bounds) = RegionSize(38 * MB, tooBig = bounds.north - bounds.south > 1)
    override fun download(name: String, bounds: Bounds) = Unit
    override fun refresh(id: Long) = Unit
    override fun cancel(id: Long) = Unit
    override fun delete(id: Long) = Unit
    override fun saveViewed(on: Boolean) = Unit
    override fun clearViewed() = Unit
}

class FakeSearch(private val result: SearchResult) : PlaceSearch {
    override suspend fun find(query: String) = result
}

val foundPlaces = SearchResult.Found(
    listOf("Приозерск" to "Ленинградская область", "Приозерский район" to "Ленинградская область", "Приозёрное" to "Выборгский район")
        .map { (title, note) -> FoundPlace(title, note, HOME, Bounds(-0.02, -0.02, 0.02, 0.02)) },
)

val tracks = listOf(3 * 60 + 10, 5 * 60 + 48, 86).mapIndexed { index, minutes ->
    val start = now - (index * 26 + 6) * 60 * MINUTE
    TrackCard(index + 1L, 10, start, start + minutes * MINUTE, 7_400.0 + index * 1_300)
}

/** Прогулка с ранением, смертью и отдыхом. */
val track = Track(looks = listOf(Vitals.Alive, Vitals.Wounded, Vitals.Dead, rest), points = (0..120).map { step ->
    val vitals = when (step) {
        in 52..62 -> Vitals.WOUNDED
        in 63..85 -> Vitals.DEAD
        in 100..110 -> rest.id
        else -> Vitals.ALIVE
    }
    TrackPoint(tracks[0].startedAt + step * 95_000L, at((sin(step / 18.0) * 260).toInt(), step * 7 - 400), vitals)
})
