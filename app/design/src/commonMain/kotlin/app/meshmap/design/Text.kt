package app.meshmap.design

import androidx.compose.foundation.text.BasicText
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
