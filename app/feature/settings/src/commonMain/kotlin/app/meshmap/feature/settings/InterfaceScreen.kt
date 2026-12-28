package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import app.meshmap.design.Caption
import app.meshmap.design.Choice
import app.meshmap.design.ListRow
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Space
import app.meshmap.design.StepSlider
import app.meshmap.design.SwitchRow
import app.meshmap.design.isLandscape
import app.meshmap.preferences.ThemeChoice
import app.meshmap.preferences.UserSettings

@Composable
public fun InterfaceScreen(
    settings: UserSettings,
    onChange: (UserSettings) -> Unit,
    onButtons: () -> Unit,
    /** Расставить кнопки карты для вертикального или горизонтального вида. */
    onArrange: (landscape: Boolean) -> Unit,
    onShareJournal: () -> Unit,
    onBack: () -> Unit,
) {
    Screen("Интерфейс", onBack) {
        ScrollColumn {
            Caption("Размер")
            StepSlider(UserSettings.SCALES, settings.scale, { onChange(settings.copy(scale = it)) })
            Caption("Тема")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                ThemeChoice.entries.forEach { theme ->
                    Choice(theme.title, theme == settings.theme, { onChange(settings.copy(theme = theme)) }, Modifier.weight(1f))
                }
            }
            Caption("На карте")
            SwitchRow("Позывные", settings.showCallsigns, { onChange(settings.copy(showCallsigns = it)) })
            SwitchRow("Метки своих", settings.showOthersMarkers, { onChange(settings.copy(showOthersMarkers = it)) })
            SwitchRow("Кнопки + и −", settings.showZoomButtons, { onChange(settings.copy(showZoomButtons = it)) })
            ListRow("Кнопки состояния", onClick = onButtons)
            Caption("Расположение кнопок")
            Arrangements(settings, onArrange)
            ListRow("Журнал ошибок", note = "Поделиться файлом, если что-то сломалось", onClick = onShareJournal)
        }
    }
}

@Composable
private fun Arrangements(settings: UserSettings, onArrange: (landscape: Boolean) -> Unit) {
    // На узком экране «Горизонтально» помещается, только когда шеврон стоит у самого края.
    val padding = if (isLandscape()) PaddingValues(Space.l, Space.m) else PaddingValues(Space.m, Space.m, Space.xs, Space.m)
    Halves {
        listOf(false to "Вертикально", true to "Горизонтально").forEach { (landscape, title) ->
            val note = if (settings.places.of(landscape).isEmpty()) "Обычное" else "Своё"
            ListRow(title, note = note, padding = padding, onClick = { onArrange(landscape) })
        }
    }
}

/** Поровну в ряд, а если самому широкому не хватает своей доли, друг под другом. */
@Composable
private fun Halves(content: @Composable () -> Unit) = Layout(content) { items, constraints ->
    val gap = Space.s.roundToPx()
    val share = (constraints.maxWidth - gap * (items.size - 1)) / items.size
    val inRow = items.all { it.maxIntrinsicWidth(Constraints.Infinity) <= share }
    val width = if (inRow) share else constraints.maxWidth
    val placed = items.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
    val height = if (inRow) placed.maxOf { it.height } else placed.sumOf { it.height } + gap * (items.size - 1)
    layout(constraints.maxWidth, height) {
        var at = 0
        placed.forEach {
            if (inRow) it.placeRelative(at, 0) else it.placeRelative(0, at)
            at += gap + if (inRow) it.width else it.height
        }
    }
}

private val ThemeChoice.title: String
    get() = when (this) {
        ThemeChoice.Dark -> "Тёмная"
        ThemeChoice.Light -> "Светлая"
        ThemeChoice.System -> "Системная"
    }
