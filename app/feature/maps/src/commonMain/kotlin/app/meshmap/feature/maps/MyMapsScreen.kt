package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.Adding
import app.meshmap.atlas.AddingFailure
import app.meshmap.atlas.MyMap
import app.meshmap.design.Card
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.ProgressRow
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.SheetDialog
import app.meshmap.design.SheetHeader
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.WideButton
import app.meshmap.design.clipSwiped
import app.meshmap.design.formatDate
import app.meshmap.design.scrollbar
import app.meshmap.files.FileKind
import app.meshmap.files.rememberFilePicker
import app.meshmap.files.rememberFileSharer
import app.meshmap.map.MapRow
import app.meshmap.map.MapThumbnail

/** [onOpen]: карта уже выбрана, осталось показать игру. [onMove]: осталось открыть [MoveMapScreen]. */
@Composable
public fun MyMapsScreen(model: MapsViewModel, onAdd: () -> Unit, onOpen: () -> Unit, onMove: () -> Unit, onBack: () -> Unit) {
    val maps by model.maps.collectAsStateWithLifecycle()
    val adding by model.adding.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val swiped = remember { SwipedRow() }
    var opened by remember { mutableStateOf<MyMap?>(null) }
    var deleting by remember { mutableStateOf<MyMap?>(null) }
    val share = rememberFileSharer()

    Screen("Мои карты", onBack) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().clipSwiped().scrollbar(list), list,
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            (adding as? Adding.Working)?.let { work ->
                item { ProgressRow(work.name, "Готовится, ${(work.progress * 100).toInt()}%", work.progress, model::cancelAdding) }
            }
            items(maps, key = { it.id }) { map ->
                SwipeRow(map.id, swiped, onDelete = { deleting = map }) {
                    MapRow(map, onShow = { model.show(map, it) }, onClick = { opened = map })
                }
            }
            if (maps.isEmpty() && adding == null) item { Empty("Своих карт нет", glyph = Glyph.Map) }
        }
        WideButton("Добавить карту", onAdd, glyph = Glyph.Plus, primary = true, enabled = adding !is Adding.Working)
    }

    AddingFailed(model)
    opened?.let { map ->
        AboutMapSheet(
            map = map,
            onOpen = { model.open(map); onOpen() },
            onMove = { if (model.startMoving(map)) onMove() },
            onShare = { model.share(map, share) },
            onDismiss = { opened = null },
        )
    }
    deleting?.let { map ->
        Dialog(
            title = "Удалить ${map.name}?",
            text = null,
            confirm = "Удалить",
            onConfirm = { model.delete(map); deleting = null },
            onDismiss = { deleting = null },
            danger = true,
        )
    }
}

@Composable
private fun AboutMapSheet(map: MyMap, onOpen: () -> Unit, onMove: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit) {
    fun closing(action: () -> Unit) = { onDismiss(); action() }
    val header = Modifier.padding(bottom = Space.l)
    SheetDialog(
        onDismiss,
        header = { SheetHeader(map.name, onDismiss, header, formatDate(map.addedAt)) { MapThumbnail(map.thumbnail, Glyph.Layers) } },
    ) {
        WideButton("Открыть", closing(onOpen), glyph = Glyph.Map, primary = true)
        if (map.canMove) WideButton("Изменить положение", closing(onMove), Modifier.padding(top = Space.s), Glyph.Move)
        WideButton("Поделиться", closing(onShare), Modifier.padding(top = Space.s), Glyph.Share)
    }
}

/** Откуда взять карту: готовый файл или картинка, которую надо поставить на место. */
@Composable
public fun AddMapScreen(model: MapsViewModel, onFile: () -> Unit, onPicture: () -> Unit, onBack: () -> Unit) {
    val pickFile = rememberFilePicker(FileKind.Any) {
        model.add(it)
        onFile()
    }
    val pickPicture = rememberFilePicker(FileKind.Picture) { model.startDraft(it, onPicture) }
    Screen("Добавить карту", onBack) {
        ScrollColumn {
            Card(Glyph.Layers, "Файл карты", FORMATS, pickFile)
            Card(Glyph.Picture, "Картинка", "JPG, PNG, WebP", pickPicture)
        }
    }
    if (model.draftFailed) {
        val close = { model.draftFailed = false }
        Dialog("Картинка не открылась", "Нужна JPG, PNG или WebP.", "Выбрать другую", { close(); pickPicture() }, close)
    }
}

/** Файл не подошёл: говорим почему и сразу даём выбрать другой. */
@Composable
private fun AddingFailed(model: MapsViewModel) {
    val pickAgain = rememberFilePicker(FileKind.Any, model::add)
    val adding by model.adding.collectAsStateWithLifecycle()
    val failed = adding as? Adding.Failed ?: return
    val text = when (failed.reason) {
        AddingFailure.UnknownFormat -> "Такой формат не подходит. Нужны $FORMATS."
        AddingFailure.Empty -> "В файле нет ничего, что можно показать на карте."
        AddingFailure.Broken -> "Файл повреждён или не дочитался."
        AddingFailure.NoSpace -> {
            val advice = "Освободите место, и карту можно будет добавить."
            Dialog("Не хватает места на телефоне", advice, "Повторить", model::retryAdding, model::cancelAdding)
            return
        }
    }
    Dialog("${failed.name} не открылся", text, "Выбрать другой файл", { model.cancelAdding(); pickAgain() }, model::cancelAdding)
}

private const val FORMATS = "KMZ, KML, MBTiles"
