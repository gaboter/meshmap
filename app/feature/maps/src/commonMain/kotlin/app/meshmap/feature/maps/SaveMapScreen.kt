package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.Caption
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Input
import app.meshmap.design.Screen
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape

/** Название для картинки, которую уже поставили на место. */
@Composable
public fun SaveMapScreen(model: MapsViewModel, onSaved: () -> Unit, onBack: () -> Unit) {
    val draft by model.draft.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf(draft?.name.orEmpty()) }
    fun submit() {
        if (name.isBlank()) return
        model.saveDraft(name)
        onSaved()
    }
    val field = @Composable { Input(name, { name = it }, hint = "Название", onDone = ::submit) }
    val button = @Composable { WideButton("Сохранить", ::submit, glyph = Glyph.Done, primary = true, enabled = name.isNotBlank()) }
    if (isLandscape()) {
        SplitScreen(side = { Header("Сохранить карту", onBack) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                field()
                button()
            }
        }
    } else {
        Screen("Сохранить карту", onBack) {
            Caption("Название")
            field()
            Spacer(Modifier.weight(1f))
            button()
        }
    }
}
