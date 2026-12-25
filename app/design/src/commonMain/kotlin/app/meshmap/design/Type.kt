package app.meshmap.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.meshmap.design.resources.Res
import app.meshmap.design.resources.fira_sans_condensed_medium
import app.meshmap.design.resources.fira_sans_condensed_regular
import app.meshmap.design.resources.fira_sans_condensed_semibold
import org.jetbrains.compose.resources.Font

@Immutable
public data class Typography(
    val title: TextStyle,
    val body: TextStyle,
    val strong: TextStyle,
    val button: TextStyle,
    val caption: TextStyle,
)

@Composable
internal fun rememberTypography(): Typography {
    val family = FontFamily(
        Font(Res.font.fira_sans_condensed_regular, FontWeight.Normal),
        Font(Res.font.fira_sans_condensed_medium, FontWeight.Medium),
        Font(Res.font.fira_sans_condensed_semibold, FontWeight.SemiBold),
    )
    return remember(family) {
        fun style(weight: FontWeight, size: Int, line: Int) =
            TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)
        Typography(
            title = style(FontWeight.SemiBold, size = 20, line = 24),
            body = style(FontWeight.Normal, size = 16, line = 22),
            strong = style(FontWeight.Medium, size = 16, line = 22),
            button = style(FontWeight.Medium, size = 15, line = 18),
            caption = style(FontWeight.Medium, size = 14, line = 18),
        )
    }
}
