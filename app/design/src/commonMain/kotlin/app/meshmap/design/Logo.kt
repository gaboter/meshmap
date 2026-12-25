package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import app.meshmap.design.resources.Res
import app.meshmap.design.resources.logo_mark
import app.meshmap.design.resources.logo_word
import org.jetbrains.compose.resources.painterResource

@Composable
public fun Logo(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        val colors = MeshmapTheme.colors
        val mark = rememberRecolored(Res.drawable.logo_mark, colors) { if (it == NightPalette.accent) colors.accent else colors.text }
        Image(mark, contentDescription = null, Modifier.size(44.dp))
        Image(
            painterResource(Res.drawable.logo_word),
            contentDescription = "meshmap",
            // Буквы p и h выступают вниз и вверх, поэтому слово чуть ниже знака.
            Modifier.padding(top = Space.s).size(width = 200.dp, height = 50.dp),
            colorFilter = ColorFilter.tint(colors.text),
        )
    }
}
