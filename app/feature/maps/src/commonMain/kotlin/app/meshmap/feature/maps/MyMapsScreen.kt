package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.Adding
import app.meshmap.atlas.AddingFailure
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.Sharing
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
import app.meshmap.session.RadioStatus

/**
 * [onOpen]: карта уже выбрана, осталось показать игру. [onMove]: осталось открыть [MoveMapScreen].
 * [onShared]: карта предложена отряду, осталось коротко об этом сказать.
 */
@Composable
public fun MyMapsScreen(
    model: MapsViewModel,
    onAdd: () -> Unit,
    onOpen: () -> Unit,
    onMove: () -> Unit,
    onBack: () -> Unit,
    onShared: () -> Unit = {},
    onEnableBluetooth: () -> Unit = {},
) {
    val maps by model.maps.collectAsStateWithLifecycle()
    val incoming by model.incoming.collectAsStateWithLifecycle()
    val adding by model.adding.collectAsStateWithLifecycle()
    val inSquad by model.inSquad.collectAsStateWithLifecycle()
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
            items(incoming, key = { it.id }) { map -> IncomingRow(map, model, swiped) }
            items(maps, key = { it.id }) { map ->
                SwipeRow(map.id, swiped, onDelete = { deleting = map }) {
                    MapRow(map, onShow = { model.show(map, it) }, onClick = { opened = map })
                }
            }
            if (maps.isEmpty() && incoming.isEmpty() && adding == null) item { Empty("Своих карт нет", glyph = Glyph.Map) }
        }
        WideButton("Добавить карту", onAdd, glyph = Glyph.Plus, primary = true, enabled = adding !is Adding.Working)
    }

    AddingFailed(model)
    SharingAnswer(model, onShared, onEnableBluetooth)
    opened?.let { map ->
        AboutMapSheet(
            map = map,
            onOpen = { model.open(map); onOpen() },
            onMove = { if (model.startMoving(map)) onMove() },
            onShare = { model.share(map, share) },
            onShareWithSquad = { model.shareWithSquad(map) }.takeIf { inSquad },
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
private fun AboutMapSheet(
    map: MyMap,
    onOpen: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    /** `null`: отряд не открыт. */
    onShareWithSquad: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    fun closing(action: () -> Unit) = { onDismiss(); action() }
    val header = Modifier.padding(bottom = Space.l)
    SheetDialog(
        onDismiss,
        header = { SheetHeader(map.name, onDismiss, header, formatDate(map.addedAt)) { MapThumbnail(map.thumbnail, Glyph.Layers) } },
    ) {
        WideButton("Открыть", closing(onOpen), glyph = Glyph.Map, primary = true, toStart = true)
        if (map.canMove) WideButton("Изменить положение", closing(onMove), Modifier.padding(top = Space.s), Glyph.Move, toStart = true)
        WideButton("Поделиться", closing(onShare), Modifier.padding(top = Space.s), Glyph.Share, toStart = true)
        if (onShareWithSquad != null) {
            WideButton("Поделиться с отрядом", closing(onShareWithSquad), Modifier.padding(top = Space.s), Glyph.People, toStart = true)
        }
    }
}

/** Чем кончилось «Поделиться с отрядом». */
@Composable
private fun SharingAnswer(model: MapsViewModel, onShared: () -> Unit, onEnableBluetooth: () -> Unit) {
    val sharing by model.sharing.collectAsStateWithLifecycle()
    LaunchedEffect(sharing) {
        if (sharing == Sharing.Sent) {
            onShared()
            model.forgetSharing()
        }
    }
    val (title, text) = when (sharing) {
        null, Sharing.Sent -> return
        Sharing.NoBluetooth -> return BluetoothNeeded(model, onEnableBluetooth)
        Sharing.NobodyNear -> "Рядом никого нет" to "Карта передаётся по Bluetooth. Подойдите к своим и попробуйте ещё раз."
        Sharing.TooBig -> "Слишком большая карта" to "Карта больше 20 МБ, по Bluetooth её не передать. Отправьте файлом."
        Sharing.Unreadable -> "Карта не отправлена" to "Файл карты не читается. Добавьте её заново."
    }
    Dialog(title, text, "Понятно", model::forgetSharing, model::forgetSharing, dismiss = null)
}

/** Bluetooth можно включить прямо отсюда. Как только он заработал, окно закрывается. */
@Composable
private fun BluetoothNeeded(model: MapsViewModel, onEnable: () -> Unit) {
    val radio by model.radio.collectAsStateWithLifecycle()
    val close = model::forgetSharing
    when (radio) {
        RadioStatus.Ready -> LaunchedEffect(Unit) { close() }
        RadioStatus.Off ->
            Dialog("Bluetooth выключен", "По нему карта передаётся отряду. Включите его и поделитесь ещё раз.", "Включить", onEnable, close, glyph = Glyph.Bluetooth)
        RadioStatus.Denied ->
            Dialog("Bluetooth не разрешён", "По нему карта передаётся отряду. Разрешите его и поделитесь ещё раз.", "Разрешить", onEnable, close, glyph = Glyph.Bluetooth)
        RadioStatus.Unsupported ->
            Dialog("Bluetooth не поддерживается", "С этого телефона карту можно отправить только файлом.", "Понятно", close, close, dismiss = null)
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
