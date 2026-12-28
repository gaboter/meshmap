package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.meshmap.design.Caption
import app.meshmap.design.ColorPicker
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.Input
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.VitalsIcon
import app.meshmap.design.VitalsSign
import app.meshmap.design.WideButton
import app.meshmap.design.control
import app.meshmap.design.isLandscape
import app.meshmap.engine.Vitals

private const val COLUMNS = 5

/** Новая кнопка состояния или правка прежней: название, значок и цвет. До [onSave] ничего не меняется. */
@Composable
public fun EditButtonScreen(
    draft: ButtonDraft,
    onChange: (ButtonDraft) -> Unit,
    /** Убранные «Жив», «Ранен» и «Мёртв». */
    removed: List<Vitals>,
    onRestore: (Vitals) -> Unit,
    onOwnColor: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    val new = draft.id == null
    val title = if (new) "Новая кнопка" else "Изменить кнопку"
    val focus = LocalFocusManager.current
    val restore = @Composable {
        if (new && removed.isNotEmpty()) {
            Caption("Вернуть")
            removed.forEach { button -> ButtonRow(button, Glyph.Plus, onClick = { onRestore(button) }) }
        }
    }
    val name = @Composable {
        Caption("Название")
        Input(draft.title, { onChange(draft.copy(title = it)) }, hint = "Например, отдых", onDone = focus::clearFocus)
    }
    val look = @Composable {
        Caption("Значок")
        Signs(draft.sign) { onChange(draft.copy(sign = it)) }
        Caption("Цвет")
        ColorPicker(draft.paint, { onChange(draft.copy(paint = it)) }, onOwnColor) { VitalsIcon(draft.look(it), Size.iconMain) }
    }
    val save = @Composable {
        WideButton(if (new) "Добавить" else "Сохранить изменения", onSave, glyph = Glyph.Done, primary = true, enabled = draft.isReady)
    }
    if (isLandscape()) {
        SplitScreen(
            side = {
                // Кнопка прижата к низу, а над клавиатурой, где места мало, листается вместе с полем.
                BoxWithConstraints {
                    Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween) {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) { Header(title, onBack); name() }
                        save()
                    }
                }
            },
        ) { Column { ScrollColumn { restore(); look() } } }
    } else {
        Screen(title, onBack) {
            ScrollColumn { restore(); name(); look() }
            save()
        }
    }
}

@Composable
private fun Signs(chosen: VitalsSign, onPick: (VitalsSign) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        VitalsSign.entries.chunked(COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                row.forEach { sign -> SignTile(sign, sign == chosen, { onPick(sign) }, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SignTile(sign: VitalsSign, chosen: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    Box(
        modifier.height(Size.touch).control(onClick, if (chosen) colors.active else colors.raised).semantics {
            contentDescription = sign.title
            selected = chosen
        },
        contentAlignment = Alignment.Center,
    ) { Icon(sign.glyph, Size.iconLarge, if (chosen) colors.textOnActive else colors.text) }
}

/** Читает вслух экранный диктор. */
private val VitalsSign.title: String
    get() = when (this) {
        VitalsSign.Home -> "Дом"
        VitalsSign.Tent -> "Палатка"
        VitalsSign.Cross -> "Крест"
        VitalsSign.Mug -> "Кружка"
        VitalsSign.Drop -> "Капля"
        VitalsSign.Clock -> "Часы"
        VitalsSign.Pause -> "Пауза"
        VitalsSign.Flag -> "Флаг"
        VitalsSign.Shield -> "Щит"
        VitalsSign.Bolt -> "Молния"
        VitalsSign.Key -> "Ключ"
        VitalsSign.Pulse -> "Пульс"
        VitalsSign.Battery -> "Батарея"
        VitalsSign.People -> "Люди"
        VitalsSign.Skull -> "Череп"
    }
