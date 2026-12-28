package app.meshmap.feature.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.meshmap.design.Caption
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Input
import app.meshmap.design.Screen
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape

/** Самый первый запуск: спрашиваем только позывной. */
@Composable
public fun FirstLaunchScreen(onSave: (String) -> Unit) {
    var callsign by rememberSaveable { mutableStateOf("") }
    fun submit() {
        if (callsign.isNotBlank()) onSave(callsign)
    }
    val landscape = isLandscape()
    SceneryScreen(bottom = Space.xl) {
        // Над клавиатурой места мало, там поле и кнопка делят его поровну.
        val shared = Modifier.weight(1f, fill = false)
        Input(callsign, { callsign = it }, hint = "Позывной", onDone = ::submit, shared.height(if (landscape) 100.dp else 88.dp))
        WideButton("Сохранить", ::submit, shared.height(if (landscape) 108.dp else 100.dp), primary = true, enabled = callsign.isNotBlank(), large = true)
    }
}

@Composable
public fun CallsignScreen(current: String, onSave: (String) -> Unit, onBack: () -> Unit) {
    TextScreen("Позывной", button = "Сохранить", onDone = onSave, onBack = onBack, initial = current)
}

@Composable
public fun CreateSquadScreen(onCreate: (String) -> Unit, onBack: () -> Unit) {
    TextScreen("Создать отряд", button = "Создать", onDone = onCreate, onBack = onBack, caption = "Название")
}

/** Экран с одним полем и одной кнопкой. */
@Composable
private fun TextScreen(
    title: String,
    button: String,
    onDone: (String) -> Unit,
    onBack: () -> Unit,
    initial: String = "",
    caption: String? = null,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    fun submit() {
        if (text.isNotBlank()) onDone(text)
    }
    val field = @Composable {
        if (caption != null) Caption(caption)
        Input(text, { text = it }, hint = "", ::submit, Modifier.focusRequester(focus))
    }
    val done = @Composable { WideButton(button, ::submit, glyph = Glyph.Done, primary = true, enabled = text.isNotBlank()) }
    if (isLandscape()) {
        SplitScreen(side = { Header(title, onBack) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) { field(); done() }
        }
    } else {
        Screen(title, onBack) {
            field()
            Spacer(Modifier.weight(1f))
            done()
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
