package app.meshmap.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.meshmap.design.Caption
import app.meshmap.design.ColorPicker
import app.meshmap.design.ColorSheet
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.ListRow
import app.meshmap.design.MeIcon
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Size
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.color
import app.meshmap.design.isLandscape
import app.meshmap.design.plural
import app.meshmap.engine.Game
import app.meshmap.preferences.UnitColor
import app.meshmap.preferences.UserSettings

/** В горизонтальном виде все строки слева видны без прокрутки, поэтому они ниже. */
private val ROW = 76.dp
private val LOW_ROW = 68.dp

/** Отряд: код, люди и мой цвет. */
@Composable
public fun SquadScreen(
    game: Game,
    callsign: String,
    settings: UserSettings,
    onChange: (UserSettings) -> Unit,
    onCode: () -> Unit,
    onPlayers: () -> Unit,
    onCallsign: () -> Unit,
    onLeave: () -> Unit,
    onBack: () -> Unit,
) {
    val landscape = isLandscape()
    val rowHeight = if (landscape) LOW_ROW else ROW
    val onColor: (UnitColor) -> Unit = { onChange(settings.copy(color = it)) }
    var painting by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }

    val people = @Composable {
        val button = if (landscape) Modifier.height(LOW_ROW) else Modifier.heightIn(min = Size.mainButton)
        WideButton("Код отряда", onCode, button, Glyph.Code, primary = true)
        val count = plural(game.people.size.toLong(), "человек", "человека", "человек")
        ListRow("Игроки", note = count, minHeight = rowHeight, onClick = onPlayers)
        ListRow("Позывной", note = callsign, minHeight = rowHeight, onClick = onCallsign)
    }
    val leave = @Composable { ListRow("Выйти из отряда", danger = true, minHeight = rowHeight, onClick = { leaving = true }) }

    if (landscape) {
        SplitScreen(
            side = {
                Header("Отряд", onBack)
                ScrollColumn { people(); leave() }
            },
            sideWidth = Modifier.fillMaxWidth(0.56f),
            pane = {
                Screen("Отряд", onBack) {
                    ScrollColumn {
                        Caption("Мой цвет")
                        ColorPicker(settings.color, onColor)
                    }
                }
            },
        )
    } else {
        Screen("Отряд", onBack) {
            ScrollColumn {
                people()
                ColorRow(settings.color) { painting = true }
                leave()
            }
        }
    }
    if (painting && !landscape) ColorSheet(settings.color, { painting = false; onColor(it) }, { painting = false })
    if (leaving) LeaveDialog(game, onLeave, onDismiss = { leaving = false })
}

@Composable
private fun ColorRow(color: UnitColor, onClick: () -> Unit) {
    ListRow("Мой цвет", onClick = onClick, trailing = {
        MeIcon(color.color, directed = true, size = Size.iconMain)
        Icon(Glyph.Forward)
    })
}
