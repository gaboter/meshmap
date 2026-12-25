package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Окно поверх карты: шторка, список, колесо. */
@Composable
public fun Modifier.panel(shape: Shape = RoundedCornerShape(Radius.panel)): Modifier = surface(shape, MeshmapTheme.colors.panel)

/** Кнопка или плашка, которая лежит прямо на карте. Днём она светлее шторок. */
@Composable
public fun Modifier.floating(shape: Shape = RoundedCornerShape(Radius.panel)): Modifier = surface(shape, MeshmapTheme.colors.float)

/** Две тени всего, что лежит поверх карты. */
@Composable
public fun Modifier.mapShadow(shape: Shape): Modifier =
    dropShadow(shape, MeshmapTheme.colors.shadowWide).dropShadow(shape, MeshmapTheme.colors.shadowClose)

@Composable
private fun Modifier.surface(shape: Shape, color: Color): Modifier =
    mapShadow(shape).clip(shape).background(color).border(1.dp, MeshmapTheme.colors.hairline, shape)

/**
 * Окно поверх карты: снизу в вертикальном виде, справа сверху в горизонтальном. Карта вокруг не затемняется.
 *
 * [onDismiss] вызывается, когда шторку утянули вниз. Нажатие мимо вызывает [onTapOutside], а если его нет,
 * карта под окном остаётся живой: её можно двигать, приближать и нажимать.
 * [header] не прокручивается. [rest] задаёт долю экрана, выше которой шторка сама не поднимается:
 * дальше её тянут пальцем.
 */
@Composable
public fun MapSheet(
    onDismiss: () -> Unit,
    onTapOutside: (() -> Unit)? = onDismiss,
    header: @Composable ColumnScope.() -> Unit = {},
    rest: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    Overlay(onTapOutside, Modifier) { Sheet(Alignment.TopEnd, onDismiss, header, rest, content) }
}

/** Окно с любым содержимым поверх обычного экрана. Всё вокруг затемнено. */
@Composable
public fun SheetDialog(
    onDismiss: () -> Unit,
    header: @Composable ColumnScope.() -> Unit = {},
    rest: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    ScrimDialog(onDismiss) { Sheet(Alignment.BottomEnd, onDismiss, header, rest, content) }
}

/** Вопрос, на который надо ответить. [danger] красит ответ красным: после него ничего не вернуть. Если выбирать не из чего, [dismiss] не нужен. */
@Composable
public fun Dialog(
    title: String,
    text: String?,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    glyph: Glyph? = null,
    dismiss: String? = "Отмена",
) {
    ScrimDialog(onDismiss) {
        // Палочки нет: вопрос не смахивают, на него отвечают.
        Sheet(Alignment.BottomEnd, onDrag = null) {
            Label(title, style = MeshmapTheme.type.title, maxLines = 3)
            if (text != null) {
                Label(text, Modifier.padding(top = Space.s), color = MeshmapTheme.colors.textSecondary, maxLines = 6)
            }
            WideButton(confirm, onConfirm, Modifier.padding(top = Space.l), glyph, primary = true, danger = danger)
            if (dismiss != null) WideButton(dismiss, onDismiss, Modifier.padding(top = Space.s))
        }
    }
}

/** Ход работы, которую надо дождаться. Прерывает её только крестик: случайное нажатие мимо окна ничего не делает. */
@Composable
public fun ProgressDialog(title: String, note: String, progress: Float, onCancel: () -> Unit) {
    ScrimDialog(onDismiss = {}) {
        Sheet(Alignment.BottomEnd, onDrag = null) { ProgressRow(title, note, progress, onCancel) }
    }
}

@Composable
private fun ScrimDialog(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    PlatformDialog(onDismiss) {
        Overlay(onDismiss, Modifier.background(MeshmapTheme.colors.scrim), content)
    }
}

@Composable
private fun Overlay(onTapOutside: (() -> Unit)?, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val touches = if (onTapOutside != null) Modifier.clickable(null, null, onClick = onTapOutside) else Modifier
    Box(Modifier.fillMaxSize().then(modifier).then(touches), content = content)
}
