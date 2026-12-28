package app.meshmap.feature.maps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.FoundPlace
import app.meshmap.atlas.OfflineRegion
import app.meshmap.atlas.RegionState
import app.meshmap.design.BackButton
import app.meshmap.design.ButtonRowPadding
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.IconButton
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.ProgressRow
import app.meshmap.design.Screen
import app.meshmap.design.SearchButton
import app.meshmap.design.SearchField
import app.meshmap.design.SheetDialog
import app.meshmap.design.SheetHeader
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.SwitchRow
import app.meshmap.design.WideButton
import app.meshmap.design.clipSwiped
import app.meshmap.design.formatDate
import app.meshmap.design.formatProgress
import app.meshmap.design.formatSize
import app.meshmap.design.isLandscape
import app.meshmap.design.scrollbar
import app.meshmap.geo.TileSource
import app.meshmap.map.Follow
import app.meshmap.map.MapCamera
import app.meshmap.map.MapScene
import app.meshmap.map.MapSurface
import app.meshmap.map.MapThumbnail
import app.meshmap.map.ZoomButtons
import app.meshmap.map.rememberGrid

private const val HINT = "Место или координаты"

@Composable
public fun OfflineMapsScreen(model: MapsViewModel, onSearch: () -> Unit, onPick: () -> Unit, onBack: () -> Unit) {
    val regions by model.regions.collectAsStateWithLifecycle()
    val viewed by model.viewed.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val swiped = remember { SwipedRow() }
    var opened by remember { mutableStateOf<OfflineRegion?>(null) }
    var deleting by remember { mutableStateOf<OfflineRegion?>(null) }
    var clearing by remember { mutableStateOf(false) }

    Screen("Офлайн-карты", onBack) {
        SearchButton(HINT, onSearch)
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().clipSwiped().scrollbar(list), list,
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            item {
                SwitchRow(
                    title = "Автосохранение карты",
                    checked = viewed.saving,
                    onChange = { on ->
                        model.saveViewed(on)
                        if (!on && viewed.bytes > 0) clearing = true
                    },
                    note = "Занимает ${formatSize(viewed.bytes)}".takeIf { viewed.bytes > 0 },
                )
            }
            items(regions, key = { it.id }) { region ->
                RegionRow(region, swiped, onOpen = { opened = region }, onDelete = { deleting = region }, onCancel = { model.cancel(region) })
            }
            if (regions.isEmpty()) item { Empty("Скачанных карт нет", glyph = Glyph.Map) }
        }
        WideButton("Выбрать участок", { model.regionTarget = null; onPick() }, glyph = Glyph.Map, primary = true)
    }

    opened?.let { region ->
        val close = { opened = null }
        val note = "${formatSize(region.bytes)}, обновлена ${formatDate(region.savedAt)}"
        SheetDialog(
            close,
            header = { SheetHeader(region.name, close, Modifier.padding(bottom = Space.l), note) { MapThumbnail(path = null, Glyph.Map) } },
        ) {
            WideButton("Обновить", { model.refresh(region); close() }, glyph = Glyph.Refresh, primary = true)
        }
    }
    deleting?.let { region ->
        Dialog(
            title = "Удалить карту «${region.name}»?",
            text = "Без интернета скачать её снова не получится.",
            confirm = "Удалить",
            onConfirm = { model.delete(region); deleting = null },
            onDismiss = { deleting = null },
            danger = true,
        )
    }
    if (clearing) {
        Dialog(
            title = "Удалить автосохранение?",
            text = "Освободится ${formatSize(viewed.bytes)}. Без интернета эти места не откроются.",
            confirm = "Удалить",
            onConfirm = { model.clearViewed(); clearing = false },
            onDismiss = { clearing = false },
            danger = true,
            dismiss = "Оставить",
        )
    }
}

/** Удалить можно только готовую карту, остальные отменяет крестик. */
@Composable
private fun RegionRow(region: OfflineRegion, swiped: SwipedRow, onOpen: () -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    when (val state = region.state) {
        RegionState.Ready -> SwipeRow(region.id, swiped, onDelete) {
            ListRow(region.name, note = "${formatSize(region.bytes)}, ${formatDate(region.savedAt)}", onClick = onOpen)
        }
        RegionState.NoSpace -> ListRow(
            region.name, note = "Не хватает места на телефоне", noteColor = MeshmapTheme.colors.enemy,
            padding = ButtonRowPadding, trailing = { IconButton(Glyph.Close, "Отменить", onCancel) },
        )
        is RegionState.Loading ->
            ProgressRow(region.name, formatProgress(state.loaded, state.total), state.progress, onCancel)
        is RegionState.WaitingForInternet ->
            ProgressRow(region.name, "Ждёт интернета, ${(state.progress * 100).toInt()}%", state.progress, onCancel)
    }
}

/** Поиск места, карту которого надо скачать. Строка открывает место на карте, стрелка сразу качает, если оно не слишком большое. */
@Composable
public fun FindRegionScreen(model: MapsViewModel, onDownload: () -> Unit, onPick: () -> Unit, onBack: () -> Unit) {
    val search by model.search.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    fun note(place: FoundPlace): String {
        val size = model.sizeOf(place.bounds)
        return listOfNotNull(place.note, if (size.tooBig) "выбрать часть" else "около ${formatSize(size.bytes)}").joinToString()
    }
    fun pick(place: FoundPlace) {
        model.forgetSearch()
        model.regionTarget = place
        onPick()
    }
    fun download(place: FoundPlace) {
        if (model.sizeOf(place.bounds).tooBig) return pick(place)
        model.forgetSearch()
        model.download(place.title, place.bounds)
        onDownload()
    }
    val field = @Composable {
        SearchField(
            query, { query = it; model.forgetSearch() }, HINT, { model.find(query) },
            busy = search == Search.Busy, focused = true,
        )
    }
    Column(
        Modifier.fillMaxSize().background(MeshmapTheme.colors.window).safeDrawingPadding().imePadding().padding(Space.s, Space.m),
        Arrangement.spacedBy(Space.s),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            BackButton(onBack, beforeLeaving = model::forgetSearch)
            field()
        }
        FoundPlaces(search, ::note, ::download, ::pick)
    }
}

/** Рамка стоит на месте, под ней двигают карту. Что в рамке, то и скачается. */
@Composable
public fun PickRegionScreen(model: MapsViewModel, onDownload: () -> Unit, onBack: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val camera = remember { MapCamera(Follow.Off, start = model.startView) }
    var target by remember { mutableStateOf(model.regionTarget) }
    var frame by remember { mutableStateOf<Rect?>(null) }
    val landscape = isLandscape()
    LaunchedEffect(target) { target?.let { camera.fit(it.bounds) } }

    // Спутник не сохраняется, поэтому и выбираем всегда на обычной карте.
    val background = TileSource.Map
    val bounds = camera.view?.let { view ->
        frame?.let { view.boundsOf(it.left.toDouble(), it.top.toDouble(), it.right.toDouble(), it.bottom.toDouble()) }
    }
    val size = bounds?.let(model::sizeOf)

    Box(Modifier.fillMaxSize()) {
        val grid = rememberGrid(camera, background, model.coverage)
        MapSurface(
            MapScene(background = background, grid = grid), camera, self = null,
            onTap = {}, onLongPress = { _, _ -> }, modifier = Modifier.fillMaxSize(),
        )
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.m)) {
            Spacer(Modifier.height(Size.touch + Space.l))
            val place = if (landscape) Modifier.padding(start = Space.m, end = Size.column + Space.xl) else Modifier.padding(horizontal = Space.m)
            DashedFrame(place.weight(1f).fillMaxWidth().onGloballyPositioned { frame = it.boundsInRoot() })
            Spacer(Modifier.height(if (landscape) 60.dp else Size.mainButton + Space.xl))
        }
        OverMap {
            SearchOverMap(model, HINT, { target = it }, onBack)
            ZoomButtons(camera)
            CreditBelow(background)
            MainButton(
                text = if (size?.tooBig == true) "Приблизьте карту" else "Скачать, около ${formatSize(size?.bytes ?: 0)}",
                onClick = {
                    if (bounds != null) model.download(target?.title, bounds)
                    onDownload()
                },
                glyph = Glyph.Download,
                enabled = size?.tooBig == false,
            )
        }
    }
}
