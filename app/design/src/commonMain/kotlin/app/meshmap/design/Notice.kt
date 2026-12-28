package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Короткое сообщение поверх экрана. Сколько ему висеть, решает тот, кто показал. */
@Composable
public fun Notice(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Radius.control)
    Box(
        modifier.mapShadow(shape).clip(shape).background(MeshmapTheme.colors.raised).heightIn(min = 48.dp)
            .padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) { Label(text, style = MeshmapTheme.type.button, maxLines = 2, align = TextAlign.Center) }
}
