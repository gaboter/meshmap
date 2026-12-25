package app.meshmap.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class UserPreferencesTest {

    @Test
    fun `Старый размер 115 становится 120`() = runBlocking {
        val preferences = UserPreferences(MemoryStore(preferencesOf(intPreferencesKey("scale") to 115)))
        assertEquals(120, preferences.settings.first().scale)
    }

    @Test
    fun `Остальные старые размеры остались ступенями`() {
        assertEquals(listOf(80, 90, 100, 130), listOf(80, 90, 100, 130).map(::nearestScale))
        assertEquals(listOf(70, 80, 90, 100, 110, 120, 130), UserSettings.SCALES)
        assertEquals(70, nearestScale(10))
        assertEquals(130, nearestScale(500))
    }

    @Test
    fun `Тема и цвет сохраняются`() = runBlocking {
        val preferences = UserPreferences(MemoryStore())
        val chosen = UserSettings(theme = ThemeChoice.System, color = UnitColor.Pink)
        preferences.save(chosen)
        assertEquals(chosen, preferences.settings.first())
    }

    @Test
    fun `Случайный цвет выбирается один раз`() = runBlocking {
        val colors = List(200) {
            val store = MemoryStore()
            val first = UserPreferences(store).settings.first().color
            assertEquals(first, UserPreferences(store).settings.first().color)
            first
        }
        assertTrue(colors.distinct().size > 5)
        assertTrue(UnitColor.CHOICE.containsAll(colors))
    }

    @Test
    fun `Выбранный раньше цвет переходит в ближайший`() = runBlocking {
        suspend fun moved(theme: ThemeChoice, night: String, day: String) = UserPreferences(
            MemoryStore(
                preferencesOf(
                    stringPreferencesKey("theme") to theme.name,
                    stringPreferencesKey("arrow_self_night") to night,
                    stringPreferencesKey("arrow_self_day") to day,
                ),
            ),
        ).settings.first().color
        assertEquals(UnitColor.Lilac, moved(ThemeChoice.Dark, night = "Violet", day = "Pink"))
        assertEquals(UnitColor.Magenta, moved(ThemeChoice.Light, night = "Violet", day = "Pink"))
        assertEquals(UnitColor.Magenta, moved(ThemeChoice.Dark, night = "Contrast", day = "Pink"))
    }

    @Test
    fun `Убранный из выбора цвет остаётся у того, кто его носит`() = runBlocking {
        assertEquals(13, UnitColor.CHOICE.size)
        for (color in UnitColor.entries - UnitColor.CHOICE) {
            val preferences = UserPreferences(MemoryStore(preferencesOf(stringPreferencesKey("color") to color.name)))
            assertEquals(color, preferences.settings.first().color)
        }
    }

    @Test
    fun `Любой номер означает какой-то цвет`() {
        assertEquals(UnitColor.entries, UnitColor.entries.map { UnitColor.of(it.ordinal) })
        assertEquals(UnitColor.of(0), UnitColor.of(UnitColor.entries.size))
        assertEquals(UnitColor.entries.toSet(), (0..255).map(UnitColor::of).toSet())
    }
}

private class MemoryStore(start: Preferences = emptyPreferences()) : DataStore<Preferences> {
    override val data = MutableStateFlow(start)
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}
