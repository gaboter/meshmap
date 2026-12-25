package app.meshmap.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.isLandscape
import app.meshmap.engine.Game
import app.meshmap.qr.QrCode

private const val WARNING = "Показывайте только своим."

/** То, по чему входят в отряд. У отряда с сервером это ссылка: она заодно подключает и к серверу. */
@Composable
public fun SquadCodeScreen(game: Game, onShare: (String) -> Unit, onChangeCode: () -> Unit, onBack: () -> Unit) {
    val code = game.link ?: game.code
    var asking by rememberSaveable { mutableStateOf(false) }
    val rows = @Composable {
        ListRow("Поделиться", onClick = { onShare(code) }, trailing = { Icon(Glyph.Share) })
        if (game.isCaptain) ListRow("Сменить код", note = "Старый перестанет работать", onClick = { asking = true })
    }
    if (isLandscape()) {
        SplitScreen(side = { Code(code) }, sideWidth = Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Header("Код отряда", onBack, note = WARNING)
                ScrollColumn { rows() }
            }
        }
    } else {
        Screen("Код отряда", onBack) {
            ScrollColumn {
                Code(code)
                Label(
                    WARNING, Modifier.fillMaxWidth().padding(vertical = Space.m),
                    MeshmapTheme.type.caption, MeshmapTheme.colors.textSecondary, align = TextAlign.Center,
                )
                rows()
            }
        }
    }
    if (asking) {
        Dialog(
            title = "Сменить код отряда?",
            text = "Остальным новый придёт сам. Старый код перестанет работать.",
            confirm = "Сменить",
            onConfirm = { asking = false; onChangeCode() },
            onDismiss = { asking = false },
        )
    }
}

/** Камере нужен чёрный код на белом, поэтому от темы он не зависит. */
@Composable
private fun Code(code: String) {
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(Radius.control)).background(Color.White).padding(32.dp)) {
        QrCode(code, Modifier.fillMaxSize())
    }
}
