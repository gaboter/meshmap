package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.meshmap.design.Caption
import app.meshmap.design.Choice
import app.meshmap.design.ListRow
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Space
import app.meshmap.design.StepSlider
import app.meshmap.design.SwitchRow
import app.meshmap.preferences.ThemeChoice
import app.meshmap.preferences.UserSettings

@Composable
public fun InterfaceScreen(settings: UserSettings, onChange: (UserSettings) -> Unit, onShareJournal: () -> Unit, onBack: () -> Unit) {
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
            SwitchRow("Чужие метки", settings.showOthersMarkers, { onChange(settings.copy(showOthersMarkers = it)) })
            SwitchRow("Кнопки + и −", settings.showZoomButtons, { onChange(settings.copy(showZoomButtons = it)) })
            ListRow("Журнал ошибок", note = "Поделиться файлом, если что-то пошло не так", onClick = onShareJournal)
        }
    }
}

private val ThemeChoice.title: String
    get() = when (this) {
        ThemeChoice.Dark -> "Тёмная"
        ThemeChoice.Light -> "Светлая"
        ThemeChoice.System -> "Системная"
    }
