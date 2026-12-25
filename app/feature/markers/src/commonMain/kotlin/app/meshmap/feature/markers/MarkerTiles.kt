package app.meshmap.feature.markers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import app.meshmap.design.CheckBox
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Space
import app.meshmap.design.raised

/** Плитки рядами. Их немного, поэтому прокручивает их весь экран целиком. */
@Composable
internal fun <T> MarkerGrid(all: List<T>, columns: Int, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        all.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun MarkerTile(title: String, modifier: Modifier, bright: Boolean = false, icon: @Composable () -> Unit) {
    val colors = MeshmapTheme.colors
    Column(
        modifier.raised(if (bright) colors.pressed else colors.raised).padding(horizontal = Space.xs, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Label(title, style = MeshmapTheme.type.caption, maxLines = 2, align = TextAlign.Center)
    }
}

/** Плитка с галочкой. */
@Composable
internal fun CheckedTile(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier, icon: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(Radius.control)).toggleable(checked, role = Role.Checkbox, onValueChange = onChange)) {
        MarkerTile(title, Modifier.fillMaxSize(), bright = checked, icon)
        CheckBox(checked, Modifier.align(Alignment.TopEnd).padding(Space.s))
    }
}
