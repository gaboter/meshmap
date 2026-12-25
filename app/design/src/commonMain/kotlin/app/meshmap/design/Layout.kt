package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo

@Composable
public fun isLandscape(): Boolean = LocalWindowInfo.current.containerSize.let { it.width > it.height }

/** Экран показан в правой половине [SplitScreen]: шапка и «назад» уже есть слева. */
private val LocalInPane = staticCompositionLocalOf { false }

/** Обычный экран: шапка с кнопкой назад, под ней содержимое. */
@Composable
public fun Screen(
    title: String,
    onBack: () -> Unit,
    note: String? = null,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalInPane.current) {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(Space.s), content = content)
        return
    }
    Column(windowModifier(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Header(title, onBack, note = note, action = action)
        content()
    }
}

/** [action]: кнопка у правого края. */
@Composable
public fun Header(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    action: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(Glyph.Back, "Назад", onBack)
        Column(Modifier.weight(1f)) {
            Label(title, style = MeshmapTheme.type.title, maxLines = 2)
            if (note != null) Label(note, style = MeshmapTheme.type.caption, color = MeshmapTheme.colors.textSecondary)
        }
        action()
    }
}

/** Две половины в горизонтальном виде: слева шапка и главное, справа список. Ширину левой задаёт [sideWidth]. */
@Composable
public fun SplitScreen(
    side: @Composable ColumnScope.() -> Unit,
    sideWidth: Modifier = Modifier.width(Size.column),
    pane: @Composable () -> Unit,
) {
    Row(windowModifier(), Arrangement.spacedBy(Space.m)) {
        Column(sideWidth.fillMaxHeight(), Arrangement.spacedBy(Space.s), content = side)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            CompositionLocalProvider(LocalInPane provides true, content = pane)
        }
    }
}

/** Содержимое с прокруткой, под ним главная кнопка, которая всегда на виду. */
@Composable
public fun ColumnScope.ScrollColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.s), content = content)
}

@Composable
private fun windowModifier() = Modifier.fillMaxSize().background(MeshmapTheme.colors.window).safeDrawingPadding().imePadding()
    .padding(horizontal = if (isLandscape()) Space.m else Space.l, vertical = Space.m)
