package app.meshmap.design

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

@Composable
public fun Label(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MeshmapTheme.type.body,
    color: Color = MeshmapTheme.colors.text,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(text, modifier, style.copy(color = color, textAlign = align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Подпись плитки по центру, до двух строк. Слово, которое не помещается целиком, становится мельче, а не рвётся. */
@Composable
public fun TileLabel(text: String, style: TextStyle = MeshmapTheme.type.button, color: Color = MeshmapTheme.colors.text) {
    val severalWords = ' ' in text.trim()
    BasicText(
        text,
        style = style.copy(color = color, textAlign = TextAlign.Center),
        softWrap = severalWords,
        maxLines = if (severalWords) 2 else 1,
        autoSize = TextAutoSize.StepBased(style.fontSize * LEAST_TILE_TEXT, style.fontSize),
    )
}

private const val LEAST_TILE_TEXT = 0.75f
