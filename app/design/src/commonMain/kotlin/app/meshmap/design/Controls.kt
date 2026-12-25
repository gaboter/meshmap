package app.meshmap.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val ControlShape = RoundedCornerShape(Radius.control)

/** Скруглённая подложка кнопки, строки или карточки. */
@Composable
public fun Modifier.raised(color: Color = MeshmapTheme.colors.raised): Modifier {
    val colors = MeshmapTheme.colors
    val filled = clip(ControlShape).background(color)
    return if (color == colors.raised) filled.border(1.dp, colors.edge, ControlShape) else filled
}

/** Общая основа кнопок: подложка и нажатие. */
@Composable
public fun Modifier.control(onClick: () -> Unit, color: Color = MeshmapTheme.colors.raised, enabled: Boolean = true): Modifier =
    alpha(if (enabled) 1f else 0.4f).raised(color).clickable(enabled, role = Role.Button, onClick = onClick)

/** Кнопка во всю ширину. [danger]: действие нельзя вернуть. [large] крупнее остальных, с неё начинают игру. */
@Composable
public fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    large: Boolean = false,
    /** Надпись и иконка другого цвета, чем обычно. */
    color: Color? = null,
    /** Прижать к левому краю: в списке кнопок иконки встают друг под другом. */
    toStart: Boolean = false,
) {
    val colors = MeshmapTheme.colors
    val (back, usual) = when {
        danger -> colors.dead to colors.onDead
        primary -> colors.active to colors.textOnActive
        else -> colors.raised to colors.text
    }
    val content = color ?: usual
    Row(
        modifier.fillMaxWidth().heightIn(min = if (large) Size.mainButton else 76.dp).control(onClick, back, enabled)
            .padding(horizontal = Space.l, vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(if (large) 14.dp else Space.m, if (toStart) Alignment.Start else Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) Icon(glyph, if (large) Size.iconLarge else Size.icon, content)
        val style = if (large) MeshmapTheme.type.title else MeshmapTheme.type.button
        Label(text, style = style, color = content, maxLines = 2, align = if (toStart) TextAlign.Start else TextAlign.Center)
    }
}

/** Квадратная кнопка с одной иконкой. [name] читает вслух экранный диктор. [danger] красит иконку: после нажатия ничего не вернуть. */
@Composable
public fun IconButton(
    glyph: Glyph,
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    color: Color = MeshmapTheme.colors.raised,
    danger: Boolean = false,
) {
    val colors = MeshmapTheme.colors
    val content = when {
        danger -> colors.enemy
        primary -> colors.textOnActive
        else -> colors.text
    }
    Box(
        modifier.size(Size.touch).control(onClick, if (primary) colors.active else color).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, Size.iconLarge, content) }
}

/** Начать или остановить запись: красный круг, во время записи красный квадрат. */
@Composable
public fun RecordButton(recording: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    Box(
        modifier.size(Size.touch).control({ onChange(!recording) }, colors.panel)
            .semantics { contentDescription = if (recording) "Остановить запись" else "Записать трек" },
        contentAlignment = Alignment.Center,
    ) { Icon(if (recording) Glyph.Stop else Glyph.Record, Size.iconLarge, colors.dead) }
}

/** Плитка: иконка, под ней подпись. [large] крупнее остальных, такие стоят на первом экране. */
@Composable
public fun Tile(
    glyph: Glyph,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    large: Boolean = false,
) {
    val content = if (danger) MeshmapTheme.colors.enemy else MeshmapTheme.colors.text
    Column(
        modifier.heightIn(min = if (large) 104.dp else 88.dp).control(onClick, enabled = enabled).padding(horizontal = Space.xs, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(glyph, if (large) Size.iconLarge else 28.dp, content)
        Label(text, style = if (large) MeshmapTheme.type.strong else MeshmapTheme.type.button, color = content, maxLines = 2, align = TextAlign.Center)
    }
}

/** Строка списка. Без [onClick] это просто сведения. У строки с [danger] красный текст: сначала она спросит. */
@Composable
public fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = MeshmapTheme.colors.textSecondary,
    selected: Boolean = false,
    danger: Boolean = false,
    minHeight: Dp = 76.dp,
    padding: PaddingValues = RowPadding,
    onClick: (() -> Unit)? = null,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {
        if (onClick != null) Icon(Glyph.Forward, color = MeshmapTheme.colors.rowText(selected, danger))
    },
) {
    val colors = MeshmapTheme.colors
    val back = if (selected) colors.active else colors.raised
    val content = colors.rowText(selected, danger)
    val base = if (onClick == null) Modifier.raised(back) else Modifier.control(onClick, back)
    Row(
        modifier.fillMaxWidth().then(base).heightIn(min = minHeight).padding(padding),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Label(title, style = MeshmapTheme.type.strong, color = content, maxLines = 2)
            if (note != null) {
                Label(note, style = MeshmapTheme.type.caption, color = if (selected || danger) content else noteColor, maxLines = 2)
            }
        }
        trailing()
    }
}

private fun Palette.rowText(selected: Boolean, danger: Boolean) = when {
    danger -> enemy
    selected -> textOnActive
    else -> text
}

private val RowPadding = PaddingValues(horizontal = Space.l, vertical = Space.m)

/** Поля строки, в конце которой стоит кнопка-иконка. */
public val ButtonRowPadding: PaddingValues = PaddingValues(start = Space.l, top = Space.s, end = Space.s, bottom = Space.s)

@Composable
public fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = MeshmapTheme.colors.textSecondary,
) {
    ListRow(title, modifier, note, noteColor, onClick = { onChange(!checked) }, trailing = { Switch(checked) })
}

@Composable
private fun Switch(checked: Boolean) {
    val colors = MeshmapTheme.colors
    val shift by animateDpAsState(if (checked) 32.dp else 4.dp)
    Box(
        Modifier.size(width = 64.dp, height = 36.dp).clip(ControlShape).background(if (checked) colors.active else colors.panel)
            .border(2.dp, if (checked) colors.active else colors.strong, ControlShape),
    ) {
        Box(
            Modifier.offset(x = shift, y = 4.dp).size(28.dp)
                .background(if (checked) colors.textOnActive else colors.textSecondary, RoundedCornerShape(2.dp)),
        )
    }
}

/** Один вариант из нескольких. */
@Composable
public fun Choice(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    val content = if (selected) colors.textOnActive else colors.text
    Column(
        modifier.heightIn(min = 76.dp).control(onClick, if (selected) colors.active else colors.raised).padding(Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(18.dp).border(2.dp, content, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(10.dp).background(content, RoundedCornerShape(50)))
        }
        Label(text, style = MeshmapTheme.type.button, color = content)
    }
}

@Composable
public fun Input(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Ссылку клавиатура не исправляет и не начинает с заглавной. */
    link: Boolean = false,
) {
    val colors = MeshmapTheme.colors
    // Курсор стоит в конце готового текста, а не перед ним.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    BasicTextField(
        value = field,
        onValueChange = {
            field = it
            onChange(it.text)
        },
        modifier = modifier.fillMaxWidth(),
        textStyle = MeshmapTheme.type.title.copy(color = colors.text),
        singleLine = true,
        cursorBrush = SolidColor(colors.text),
        keyboardOptions = if (link) {
            KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done)
        } else {
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)
        },
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        interactionSource = interactions,
        decorationBox = { text ->
            Box(
                Modifier.heightIn(min = 80.dp).clip(ControlShape).background(colors.raised)
                    .border(if (focused) 2.dp else 1.5.dp, if (focused) colors.active else colors.strong, ControlShape)
                    .padding(horizontal = Space.l),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Label(hint, style = MeshmapTheme.type.title, color = colors.textMuted)
                text()
            }
        },
    )
}

/** Крупная карточка с выбором: иконка, что это и что подойдёт. */
@Composable
public fun Card(glyph: Glyph, title: String, note: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListRow(
        title, modifier.heightIn(min = 128.dp), note, onClick = onClick,
        leading = { Box(Modifier.padding(end = Space.xs)) { Icon(glyph, Size.iconLarge) } },
        trailing = {},
    )
}

/** Строка с полоской хода работы вдоль нижнего края. */
@Composable
public fun ProgressRow(
    title: String,
    note: String,
    progress: Float,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
) {
    Box(modifier.clip(ControlShape)) {
        ListRow(title, note = note, padding = ButtonRowPadding, leading = leading, trailing = { IconButton(Glyph.Close, "Отменить", onCancel) })
        ProgressStrip(progress, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
public fun ProgressStrip(progress: Float, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    Box(modifier.fillMaxWidth().height(4.dp).background(colors.pressed)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(colors.active))
    }
}

@Composable
public fun CheckBox(checked: Boolean, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier.size(20.dp).clip(shape)
            .then(if (checked) Modifier.background(colors.active) else Modifier.border(2.dp, colors.text, shape)),
        contentAlignment = Alignment.Center,
    ) { if (checked) Icon(Glyph.Done, 16.dp, colors.textOnActive) }
}

/** Подпись над полем или группой строк. */
@Composable
public fun Caption(text: String, modifier: Modifier = Modifier) {
    Label(text, modifier.padding(vertical = Space.xs), MeshmapTheme.type.caption, MeshmapTheme.colors.textSecondary)
}

/** Поле поиска. Пока ищем, вместо крестика крутится стрелка. Поверх карты ему нужна тень: [mapShadow]. */
@Composable
public fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    focused: Boolean = false,
) {
    val colors = MeshmapTheme.colors
    val focus = remember { FocusRequester() }
    var typing by remember { mutableStateOf(focused) }
    LaunchedEffect(Unit) { if (focused) focus.requestFocus() }
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { typing = it.isFocused },
        textStyle = MeshmapTheme.type.body.copy(color = colors.text),
        singleLine = true,
        cursorBrush = SolidColor(colors.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        decorationBox = { text ->
            SearchFrame(if (typing) colors.strong else colors.hairline) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Label(hint, color = colors.textSecondary)
                    text()
                }
                when {
                    busy -> Spinner()
                    value.isNotEmpty() -> Box(
                        Modifier.size(48.dp).clip(ControlShape).clickable(role = Role.Button) { onChange("") }
                            .semantics { contentDescription = "Стереть" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Glyph.Close) }
                }
            }
        },
    )
}

/** Выглядит как поле поиска, а открывает экран поиска. */
@Composable
public fun SearchButton(hint: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.clip(ControlShape).clickable(role = Role.Button, onClick = onClick)) {
        SearchFrame { Label(hint, color = MeshmapTheme.colors.textSecondary) }
    }
}

@Composable
private fun SearchFrame(border: Color = MeshmapTheme.colors.hairline, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(Size.touch).clip(ControlShape).background(MeshmapTheme.colors.float).border(1.dp, border, ControlShape)
            .padding(start = Space.l, end = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyph.Search)
        content()
    }
}

@Composable
public fun Spinner(modifier: Modifier = Modifier) {
    val turn = rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(1_200, easing = LinearEasing)))
    Icon(Glyph.Refresh, modifier = modifier.graphicsLayer { rotationZ = turn.value })
}

/** Пустой список: почему здесь ничего нет. */
@Composable
public fun Empty(text: String, modifier: Modifier = Modifier, glyph: Glyph? = null) {
    val color = MeshmapTheme.colors.textSecondary
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = if (glyph == null) Space.xl else 40.dp),
        verticalArrangement = Arrangement.spacedBy(Space.m),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (glyph != null) Icon(glyph, Size.iconMain, color)
        Label(text, style = MeshmapTheme.type.strong, color = color, maxLines = 4, align = TextAlign.Center)
    }
}

/** Тонкая полоса справа: где я в длинном списке. Не видна, если всё помещается. */
@Composable
public fun Modifier.scrollbar(state: LazyListState): Modifier {
    val color = MeshmapTheme.colors.textMuted
    return drawWithContent {
        drawContent()
        val info = state.layoutInfo
        val visible = info.visibleItemsInfo.size
        if (visible == 0 || visible >= info.totalItemsCount) return@drawWithContent
        val passed = state.firstVisibleItemIndex.toFloat() / (info.totalItemsCount - visible)
        drawScrollbar(color, visible.toFloat() / info.totalItemsCount, passed, right = size.width)
    }
}

/** То же для обычной колонки. Полоса стоит на поле справа от неё и ничего не закрывает. */
@Composable
public fun Modifier.scrollbar(state: ScrollState): Modifier {
    val color = MeshmapTheme.colors.textMuted
    return drawWithContent {
        drawContent()
        if (state.maxValue == 0 || state.maxValue == Int.MAX_VALUE) return@drawWithContent
        val passed = state.value.toFloat() / state.maxValue
        drawScrollbar(color, size.height / (size.height + state.maxValue), passed, right = size.width + 10.dp.toPx())
    }
}

private fun DrawScope.drawScrollbar(color: Color, share: Float, passed: Float, right: Float) {
    val length = (size.height * share).coerceAtLeast(32.dp.toPx())
    val width = 4.dp.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(right - width, (size.height - length) * passed.coerceAtMost(1f)),
        size = androidx.compose.ui.geometry.Size(width, length),
        cornerRadius = CornerRadius(width / 2),
    )
}
