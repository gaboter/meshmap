package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Notice
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.StepSlider
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.design.raised
import app.meshmap.design.rememberClock
import app.meshmap.engine.Game
import app.meshmap.engine.Pace
import kotlinx.coroutines.delay

private const val TITLE = "Частота обмена"
private const val NOTICE_MS = 5_000L

/** Когда телефоны отряда шлют место. Капитан меняет, остальные смотрят. */
@Composable
public fun PaceScreen(game: Game, onApply: (Pace) -> Unit, onBack: () -> Unit) {
    val now by rememberClock()
    val author = game.paceAuthor(now)
    if (!game.isCaptain) {
        Screen(TITLE, onBack, note = author) { ScrollColumn { Values(game.pace.rule) } }
        return
    }

    // Пока правили, новую частоту мог раздать сервер. Тогда правка начинается с неё.
    var draft by remember(game.pace.rule, game.pace.setAt) { mutableStateOf(game.pace.rule) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        delay(NOTICE_MS)
        notice = null
    }
    val button = @Composable {
        WideButton(
            "Применить всем",
            onClick = { onApply(draft); notice = "Отправлено, на связи ${game.reach(now)}" },
            Modifier.heightIn(min = Size.mainButton), Glyph.Share, primary = true, enabled = draft != game.pace.rule,
        )
    }

    if (isLandscape()) {
        SplitScreen(
            side = {
                Header(TITLE, onBack, note = author)
                NoticeArea(notice, Modifier.weight(1f)) {}
                button()
            },
            pane = { Column { ScrollColumn { Sliders(draft) { draft = it } } } },
        )
    } else {
        Screen(TITLE, onBack, note = author) {
            NoticeArea(notice, Modifier.weight(1f)) { Column { ScrollColumn { Sliders(draft) { draft = it } } } }
            button()
        }
    }
}

/** Сообщение ложится поверх [content] у самой кнопки. */
@Composable
private fun NoticeArea(text: String?, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth()) {
        content()
        if (text != null) Notice(text, Modifier.align(Alignment.BottomCenter).padding(bottom = Space.xs))
    }
}

@Composable
private fun Sliders(pace: Pace, onChange: (Pace) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Block(AnnotatedString("Отправлять место бойца раз в"), "Чаще: карта живее, но больше расход батареи") {
            StepSlider(Pace.EVERY, pace.everySecs, { onChange(pace.copy(everySecs = it)) }, label = ::formatPause)
        }
        Block(AnnotatedString("Отправлять раньше, если переместился больше на"), "Свернул или остановился, а на карте идёт прямо") {
            StepSlider(Pace.DRIFT, pace.driftM, { onChange(pace.copy(driftM = it)) }, label = { "$it м" })
        }
        val notOften = buildAnnotatedString {
            append("Отправлять ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("не") }
            append(" чаще, чем раз в")
        }
        Block(notOften, "Реже: повороты на карте видны с опозданием") {
            StepSlider(Pace.PAUSE, pace.pauseSecs, { onChange(pace.copy(pauseSecs = it)) }, label = ::formatPause)
        }
    }
}

/** Ползунок с названием сверху и пояснением снизу. */
@Composable
private fun Block(title: AnnotatedString, note: String, slider: @Composable () -> Unit) {
    val (type, colors) = MeshmapTheme.type to MeshmapTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(title, style = type.caption.copy(color = colors.textSecondary))
        slider()
        Label(note, style = type.caption.copy(fontWeight = FontWeight.Normal), color = colors.textSecondary, maxLines = 2)
    }
}

@Composable
private fun Values(pace: Pace) {
    val (type, colors) = MeshmapTheme.type to MeshmapTheme.colors
    Column(Modifier.fillMaxWidth().raised().padding(horizontal = Space.l, vertical = Space.s)) {
        listOf(
            "Отправлять место бойца раз в" to formatPause(pace.everySecs),
            "Раньше, если переместился больше на" to "${pace.driftM} м",
            "Не чаще, чем раз в" to formatPause(pace.pauseSecs),
        ).forEach { (title, value) ->
            Row(Modifier.heightIn(min = 40.dp), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
                Label(title, Modifier.weight(1f), color = colors.textSecondary, maxLines = 2)
                Label(value, style = type.strong)
            }
        }
    }
    Label("Меняют капитан и сервер", style = type.caption.copy(fontWeight = FontWeight.Normal), color = colors.textSecondary)
}
