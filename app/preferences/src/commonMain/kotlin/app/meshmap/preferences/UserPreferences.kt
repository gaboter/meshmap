package app.meshmap.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.meshmap.geo.TileSource
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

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
    val color: UnitColor = UnitColor.Blue,
    /** Что лежит под бойцами. `null`: ничего, только сетка. */
    val background: TileSource? = TileSource.Map,
    val showCallsigns: Boolean = true,
    val showZoomButtons: Boolean = true,
    val showOthersMarkers: Boolean = true,
    /** Срок новой метки, минуты. Запоминается последний выбор. */
    val markerMinutes: Int = 15,
) {
    public companion object {
        public val SCALES: List<Int> = (70..130 step 10).toList()
        public val MARKER_MINUTES: List<Int> = listOf(5, 15, 30, 60)
    }
}

public class UserPreferences(private val store: DataStore<Preferences>) {

    public val settings: Flow<UserSettings> = store.data.onStart { store.edit(::chooseColor) }.map { saved ->
        val default = UserSettings()
        UserSettings(
            scale = saved[SCALE]?.let(::nearestScale) ?: default.scale,
            theme = saved.enum(THEME, default.theme),
            color = saved.enum(COLOR, default.color),
            background = when (val name = saved[BACKGROUND]) {
                null -> default.background
                else -> TileSource.entries.find { it.name == name }
            },
            showCallsigns = saved[CALLSIGNS] ?: default.showCallsigns,
            showZoomButtons = saved[ZOOM_BUTTONS] ?: default.showZoomButtons,
            showOthersMarkers = saved[OTHERS_MARKERS] ?: default.showOthersMarkers,
            markerMinutes = saved[MARKER_MINUTES] ?: default.markerMinutes,
        )
    }

    public suspend fun save(settings: UserSettings) {
        store.edit { saved ->
            saved[SCALE] = settings.scale
            saved[THEME] = settings.theme.name
            saved[COLOR] = settings.color.name
            saved[BACKGROUND] = settings.background?.name ?: NO_BACKGROUND
            saved[CALLSIGNS] = settings.showCallsigns
            saved[ZOOM_BUTTONS] = settings.showZoomButtons
            saved[OTHERS_MARKERS] = settings.showOthersMarkers
            saved[MARKER_MINUTES] = settings.markerMinutes
        }
    }

    private companion object {
        val SCALE = intPreferencesKey("scale")
        const val NO_BACKGROUND = "None"
        val BACKGROUND = stringPreferencesKey("background")
        val CALLSIGNS = booleanPreferencesKey("callsigns")
        val ZOOM_BUTTONS = booleanPreferencesKey("zoom_buttons")
        val OTHERS_MARKERS = booleanPreferencesKey("others_markers")
        val MARKER_MINUTES = intPreferencesKey("marker_minutes")
    }
}

/** Раньше были ступени 80, 90, 100, 115, 130. Теперь шаг ровный, и 115 становится 120. */
internal fun nearestScale(saved: Int): Int =
    ((saved / 10.0).roundToInt() * 10).coerceIn(UserSettings.SCALES.first(), UserSettings.SCALES.last())

private val THEME = stringPreferencesKey("theme")
private val COLOR = stringPreferencesKey("color")

/** При первом запуске цвет выбирает случай. Тому, кто раньше выбрал свой, достаётся ближайший из нынешних. */
private fun chooseColor(saved: MutablePreferences) {
    if (COLOR !in saved) saved[COLOR] = (saved.oldColor() ?: UnitColor.CHOICE.random()).name
}

/** Раньше у каждой темы был свой цвет. Чёрно-белый стоял у всех с самого начала, поэтому выбором не считается. */
private fun Preferences.oldColor(): UnitColor? {
    val night = OLD_COLORS[this[stringPreferencesKey("arrow_self_night")]]?.first
    val day = OLD_COLORS[this[stringPreferencesKey("arrow_self_day")]]?.second
    return if (this[THEME] == ThemeChoice.Light.name) day ?: night else night ?: day
}

/** Прежнее имя цвета и что к нему ближе всего: к ночному оттенку и к дневному. */
private val OLD_COLORS = mapOf(
    "Sky" to (UnitColor.Azure to UnitColor.Blue),
    "Teal" to (UnitColor.Teal to UnitColor.Sea),
    "Green" to (UnitColor.Emerald to UnitColor.Green),
    "Yellow" to (UnitColor.Olive to UnitColor.Olive),
    "Orange" to (UnitColor.Beige to UnitColor.Beige),
    "Pink" to (UnitColor.Pink to UnitColor.Magenta),
    "Violet" to (UnitColor.Lilac to UnitColor.Violet),
)

private inline fun <reified T : Enum<T>> Preferences.enum(key: Preferences.Key<String>, default: T): T =
    enumValues<T>().find { it.name == this[key] } ?: default
