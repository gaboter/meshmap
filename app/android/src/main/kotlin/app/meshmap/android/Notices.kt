package app.meshmap.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.meshmap.design.Notice
import app.meshmap.design.Space
import kotlinx.coroutines.delay

/** Короткие сообщения поверх обычных экранов. У карты свои: там им надо обходить кнопки. */
internal class Notices {
    var text: String? by mutableStateOf(null)
        private set

    fun say(text: String) {
        this.text = text
    }

    fun hide() {
        text = null
    }
}

internal val LocalNotices = staticCompositionLocalOf<Notices> { error("Экран должен быть внутри WithNotices") }

@Composable
internal fun WithNotices(content: @Composable () -> Unit) {
    val notices = remember { Notices() }
    CompositionLocalProvider(LocalNotices provides notices) {
        Box(Modifier.fillMaxSize()) {
            content()
            val text = notices.text ?: return@Box
            LaunchedEffect(text) {
                delay(SHOWN_MS)
                notices.hide()
            }
            Notice(text, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(horizontal = Space.m).padding(bottom = ABOVE_BUTTON))
        }
    }
}

private const val SHOWN_MS = 5_000L

/** Чтобы не закрыть кнопку внизу экрана. */
private val ABOVE_BUTTON = 112.dp
