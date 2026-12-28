package app.meshmap.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.meshmap.engine.Paint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class UserPreferencesTest {

    @Test
    fun `Тема и цвет сохраняются`() = runBlocking {
        for (color in listOf(Paint.Ready(8), Paint.Own(0x7A5CFF), Paint.Own(0x00000F))) {
            val preferences = UserPreferences(MemoryStore())
            val chosen = UserSettings(theme = ThemeChoice.System, color = color)
            preferences.save(chosen)
            assertEquals(chosen, preferences.settings.first())
        }
    }

    @Test
    fun `Места кнопок сохраняются отдельно для двух положений экрана`() = runBlocking {
        val store = MemoryStore()
        val spot = Spot(8f, 20.5f, fromRight = true, fromBottom = true)
        val places = ButtonPlaces().with(landscape = true, mapOf("follow" to spot))
        UserPreferences(store).save(UserSettings(places = places))
        val read = UserPreferences(store).settings.first().places
        assertEquals(emptyMap(), read.of(landscape = false))
        assertEquals(mapOf("follow" to spot), read.of(landscape = true))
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
        assertTrue(colors.all { it is Paint.Ready && it.number in 0..<UserSettings.READY_COLORS })
    }

    @Test
    fun `Вместо непонятного цвета выбирается новый`() = runBlocking {
        val store = MemoryStore(preferencesOf(stringPreferencesKey("color") to "Lilac"))
        val color = UserPreferences(store).settings.first().color
        assertEquals(color, UserPreferences(store).settings.first().color)
    }
}

private class MemoryStore(start: Preferences = emptyPreferences()) : DataStore<Preferences> {
    override val data = MutableStateFlow(start)
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}
