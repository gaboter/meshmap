package app.meshmap.feature.markers

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import app.meshmap.design.CheckBox
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.design.plural
import app.meshmap.files.loadPicture
import app.meshmap.markers.Choice
import app.meshmap.markers.MarkerKits
import app.meshmap.markers.OwnIcon
import app.meshmap.markers.SharedMarker

/** Что делает главная кнопка с отмеченными метками. */
private class PickAction(val verb: String, val glyph: Glyph, val danger: Boolean = false)

@Composable
public fun ShareMarkersScreen(
    markers: List<Choice.Own>,
    pictures: Map<String, ImageBitmap>,
    onSend: (List<Choice.Own>) -> Unit,
    onBack: () -> Unit,
) {
    val picked = remember(markers) { mutableStateOf(markers.toSet()) }
    PickMarkers("Поделиться", markers, { it.title to pictures[it.id] }, picked, PickAction("Отправить", Glyph.Share), onSend, onBack)
}

@Composable
public fun OpenedKitScreen(markers: List<SharedMarker>, onAdd: (List<SharedMarker>) -> Unit, onBack: () -> Unit) {
    val shown = remember(markers) { markers.associateWith { loadPicture(it.picture, MarkerKits.PICTURE_SIDE) }.filterValues { it != null } }
    val good = shown.keys.toList()
    val broken = markers.size - good.size
    val picked = remember(markers) { mutableStateOf(good.toSet()) }
    PickMarkers(
        "Набор меток", good, { it.title to shown[it] }, picked, PickAction("Добавить", Glyph.Done), onAdd, onBack,
        problem = if (broken > 0) "${plural(broken.toLong(), "метка не открылась", "метки не открылись", "меток не открылись")}" else null,
    )
}

/** Удаляются только свои метки, в том числе те, что стоят в колесе. */
@Composable
public fun DeleteMarkersScreen(
    markers: List<Choice.Own>,
    pictures: Map<String, ImageBitmap>,
    onDelete: (List<Choice.Own>) -> Unit,
    onBack: () -> Unit,
) {
    val picked = remember(markers) { mutableStateOf(emptySet<Choice.Own>()) }
    var asking by remember { mutableStateOf<List<Choice.Own>?>(null) }
    val action = PickAction("Удалить", Glyph.Trash, danger = true)
    PickMarkers("Удалить метки", markers, { it.title to pictures[it.id] }, picked, action, { asking = it }, onBack)
    asking?.let { chosen ->
        val one = chosen.singleOrNull()
        Dialog(
            title = if (one != null) "Удалить метку «${one.title}»?" else "Удалить ${markersCount(chosen.size)}?",
            text = "На карте у всех ${if (one != null) "она останется, пока не выйдет её" else "они останутся, пока не выйдет их"} время.",
            confirm = "Удалить",
            onConfirm = { asking = null; onDelete(chosen) },
            onDismiss = { asking = null },
            danger = true,
        )
    }
}

@Composable
private fun <T> PickMarkers(
    title: String,
    markers: List<T>,
    look: (T) -> Pair<String, ImageBitmap?>,
    pickedState: MutableState<Set<T>>,
    action: PickAction,
    onDone: (List<T>) -> Unit,
    onBack: () -> Unit,
    problem: String? = null,
) {
    var picked by pickedState
    val all = picked.size == markers.size
    val everything = @Composable {
        ListRow(
            "Выбрать все",
            note = problem,
            noteColor = MeshmapTheme.colors.enemy,
            onClick = { picked = if (all) emptySet() else markers.toSet() },
            trailing = { CheckBox(all) },
        )
    }
    val tiles = @Composable { size: Modifier ->
        MarkerGrid(markers, columns = 3) { marker, modifier ->
            val (name, picture) = look(marker)
            CheckedTile(name, marker in picked, { on -> picked = if (on) picked + marker else picked - marker }, modifier.then(size)) {
                OwnIcon(picture, 44.dp)
            }
        }
    }
    val button = @Composable {
        WideButton(
            if (picked.isEmpty()) action.verb else "${action.verb} ${markersCount(picked.size)}", { onDone(markers.filter(picked::contains)) },
            glyph = action.glyph, primary = true, enabled = picked.isNotEmpty(), danger = action.danger,
        )
    }
    if (isLandscape()) {
        SplitScreen(side = {
            Header(title, onBack)
            everything()
            Spacer(Modifier.weight(1f))
            button()
        }) { Screen(title, onBack) { ScrollColumn { tiles(Modifier.aspectRatio(1f)) } } }
    } else {
        Screen(title, onBack) {
            everything()
            ScrollColumn { tiles(Modifier.height(128.dp)) }
            button()
        }
    }
}

private fun markersCount(count: Int) = plural(count.toLong(), "метку", "метки", "меток")
