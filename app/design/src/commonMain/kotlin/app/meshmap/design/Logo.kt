package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import app.meshmap.design.resources.Res
import app.meshmap.design.resources.logo
import org.jetbrains.compose.resources.painterResource

/** Знак со словом, одним цветом темы. Где тесно, уменьшается целиком. */
@Composable
public fun Logo(modifier: Modifier = Modifier) {
    Image(
        painterResource(Res.drawable.logo),
        contentDescription = "meshmap",
        modifier.widthIn(max = 276.dp).aspectRatio(276 / 54.5f),
        colorFilter = ColorFilter.tint(MeshmapTheme.colors.text),
    )
}
