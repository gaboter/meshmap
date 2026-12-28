package app.meshmap.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.meshmap.design.ColorField
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Hsv
import app.meshmap.design.HueBar
import app.meshmap.design.MeIcon
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Screen
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.design.of
import app.meshmap.engine.Paint
import app.meshmap.preferences.ThemeChoice
import app.meshmap.preferences.UserSettings

private const val TITLE = "Свой цвет"

/** Капля в строке «Мой цвет» и в примере. */
internal val DROP = 26.dp

/** Любой цвет. [onDone] вызывается один раз, по «Готово». [sample] рисует то, что красят: каплю или знак состояния. */
@Composable
public fun OwnColorScreen(
    start: Paint,
    onDone: (Paint) -> Unit,
    onBack: () -> Unit,
    sample: @Composable (Paint) -> Unit = { MeIcon(it, directed = true, size = DROP) },
) {
    val colors = MeshmapTheme.colors
    var color by rememberSaveable(stateSaver = Hsv.Saver) { mutableStateOf(Hsv.of(colors.of(start))) }
    val done = @Composable { WideButton("Готово", { onDone(color.paint) }, glyph = Glyph.Done, primary = true) }
    val pickers: @Composable ColumnScope.() -> Unit = {
        ColorField(color, { color = it }, Modifier.weight(1f).fillMaxWidth())
        HueBar(color, { color = it })
    }
    if (isLandscape()) {
        SplitScreen(side = {
            Header(TITLE, onBack)
            Example(color.paint, sample)
            Spacer(Modifier.weight(1f))
            done()
        }) { Column(verticalArrangement = Arrangement.spacedBy(Space.s), content = pickers) }
    } else {
        Screen(TITLE, onBack) {
            Example(color.paint, sample)
            pickers()
            Box(Modifier.padding(top = Space.s)) { done() }
        }
    }
}

/** Как цвет виден сразу на тёмной и на светлой карте. */
@Composable
private fun Example(paint: Paint, sample: @Composable (Paint) -> Unit) {
    Row(Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(Radius.control))) {
        listOf(ThemeChoice.Dark, ThemeChoice.Light).forEach { theme ->
            MeshmapTheme(UserSettings(theme = theme)) {
                Box(Modifier.weight(1f).fillMaxHeight().background(MeshmapTheme.colors.forest), Alignment.Center) { sample(paint) }
            }
        }
    }
}
