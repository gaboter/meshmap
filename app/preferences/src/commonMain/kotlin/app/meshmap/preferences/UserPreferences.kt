package app.meshmap.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.meshmap.engine.Paint
import app.meshmap.geo.TileSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlin.random.Random
import kotlinx.serialization.json.Json

public enum class ThemeChoice {
    Dark,
    Light,

    /** Как в телефоне. */
    System,
}

/** То, что игрок настроил под себя. */
public data class UserSettings(
    /** Размер интерфейса, проценты. */
    val scale: Int = 100,
    val theme: ThemeChoice = ThemeChoice.Dark,
    /** Мой цвет. Его видит весь отряд. */
    val color: Paint = Paint.Ready(0),
    /** Что лежит под бойцами. `null`: ничего, только сетка. */
    val background: TileSource? = TileSource.Map,
    val showCallsigns: Boolean = true,
    val showZoomButtons: Boolean = true,
    val showOthersMarkers: Boolean = true,
    /** Срок новой метки, минуты. Запоминается последний выбор. */
    val markerMinutes: Int = 15,
    val places: ButtonPlaces = ButtonPlaces(),
) {
    public companion object {
        public val SCALES: List<Int> = (70..130 step 10).toList()
        public val MARKER_MINUTES: List<Int> = listOf(5, 15, 30, 60)

        /** Сколько в палитре готовых цветов. */
        public const val READY_COLORS: Int = 10
    }
}

public class UserPreferences(private val store: DataStore<Preferences>) {

    public val settings: Flow<UserSettings> = store.data.onStart { chooseColor() }.map { saved ->
        val default = UserSettings()
        UserSettings(
            scale = saved[SCALE] ?: default.scale,
            theme = saved.enum(THEME, default.theme),
            color = readPaint(saved[COLOR]) ?: default.color,
            background = when (val name = saved[BACKGROUND]) {
                null -> default.background
                else -> TileSource.entries.find { it.name == name }
            },
            showCallsigns = saved[CALLSIGNS] ?: default.showCallsigns,
            showZoomButtons = saved[ZOOM_BUTTONS] ?: default.showZoomButtons,
            showOthersMarkers = saved[OTHERS_MARKERS] ?: default.showOthersMarkers,
            markerMinutes = saved[MARKER_MINUTES] ?: default.markerMinutes,
            places = saved[PLACES]?.let(Json::decodeFromString) ?: default.places,
        )
    }

    public suspend fun save(settings: UserSettings) {
        store.edit { saved ->
            saved[SCALE] = settings.scale
            saved[THEME] = settings.theme.name
            saved[COLOR] = settings.color.text
            saved[BACKGROUND] = settings.background?.name ?: NO_BACKGROUND
            saved[CALLSIGNS] = settings.showCallsigns
            saved[ZOOM_BUTTONS] = settings.showZoomButtons
            saved[OTHERS_MARKERS] = settings.showOthersMarkers
            saved[MARKER_MINUTES] = settings.markerMinutes
            saved[PLACES] = Json.encodeToString(settings.places)
        }
    }

    /** При первом запуске цвет выбирает случай. */
    private suspend fun chooseColor() {
        store.edit { saved -> if (readPaint(saved[COLOR]) == null) saved[COLOR] = Paint.Ready(Random.nextInt(UserSettings.READY_COLORS)).text }
    }

    private companion object {
        val SCALE = intPreferencesKey("scale")
        val THEME = stringPreferencesKey("theme")
        val COLOR = stringPreferencesKey("color")
        const val NO_BACKGROUND = "None"
        val BACKGROUND = stringPreferencesKey("background")
        val CALLSIGNS = booleanPreferencesKey("callsigns")
        val ZOOM_BUTTONS = booleanPreferencesKey("zoom_buttons")
        val OTHERS_MARKERS = booleanPreferencesKey("others_markers")
        val MARKER_MINUTES = intPreferencesKey("marker_minutes")
        val PLACES = stringPreferencesKey("button_places")
    }
}

/** Готовый цвет хранится номером, свой как `#7A5CFF`. */
private val Paint.text: String
    get() = when (this) {
        is Paint.Ready -> "$number"
        is Paint.Own -> "#" + rgb.toString(16).padStart(6, '0')
    }

private fun readPaint(text: String?): Paint? = when {
    text == null -> null
    text.startsWith("#") -> text.drop(1).toIntOrNull(16)?.let(Paint::Own)
    else -> text.toIntOrNull()?.let(Paint::Ready)
}

private inline fun <reified T : Enum<T>> Preferences.enum(key: Preferences.Key<String>, default: T): T =
    enumValues<T>().find { it.name == this[key] } ?: default
