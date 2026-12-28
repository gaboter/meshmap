package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.FoundPlace
import app.meshmap.atlas.SearchResult
import app.meshmap.design.ButtonRowPadding
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.IconButton
import app.meshmap.design.ListRow
import app.meshmap.design.SearchField
import app.meshmap.design.Radius
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.isLandscape
import app.meshmap.design.mapShadow
import app.meshmap.design.panel
import app.meshmap.design.scrollbar
import app.meshmap.map.MapBackButton

/** Результаты под полем поиска или причина, по которой их нет. С [onDownload] у каждого места есть ещё и стрелка «Скачать». */
@Composable
internal fun FoundPlaces(
    search: Search,
    note: (FoundPlace) -> String? = { it.note },
    onDownload: ((FoundPlace) -> Unit)? = null,
    onPick: (FoundPlace) -> Unit,
) {
    val result = (search as? Search.Done)?.result ?: return
    val list = rememberLazyListState()
    val places = (result as? SearchResult.Found)?.places.orEmpty()
    LazyColumn(Modifier.fillMaxWidth().panel().padding(Space.s).scrollbar(list), list, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(places) { place ->
            if (onDownload == null) {
                ListRow(place.title, note = note(place), onClick = { onPick(place) })
            } else {
                ListRow(
                    place.title, note = note(place), padding = ButtonRowPadding, onClick = { onPick(place) },
                    trailing = { IconButton(Glyph.Download, "Скачать ${place.title}", { onDownload(place) }) },
                )
            }
        }
        if (places.isEmpty()) {
            item {
                Empty(
                    when (result) {
                        is SearchResult.Found -> "Ничего не нашли"
                        SearchResult.NoInternet -> "Нет интернета. Ищите по координатам."
                        SearchResult.Failed -> "Поиск не отвечает. Попробуйте позже"
                    },
                    glyph = Glyph.Search,
                )
            }
        }
    }
}

/** Верх карты: «назад» и поле поиска, под ними найденное. [reserve]: сколько места справа от поля занято другой кнопкой. */
@Composable
internal fun SearchOverMap(model: MapsViewModel, hint: String, onPick: (FoundPlace) -> Unit, onBack: () -> Unit, reserve: Dp = 0.dp) {
    val search by model.search.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    val landscape = isLandscape()
    // В горизонтальном виде поиск не заходит на колонку справа, где главная кнопка.
    Column(Modifier.padding(end = if (landscape) Size.column + Space.m else 0.dp), Arrangement.spacedBy(Space.s)) {
        Row(Modifier.padding(end = if (landscape) 0.dp else reserve), Arrangement.spacedBy(Space.s)) {
            MapBackButton(onBack, model::forgetSearch)
            SearchField(
                value = query,
                onChange = {
                    query = it
                    model.forgetSearch()
                },
                hint = hint,
                onSearch = {
                    focus.clearFocus()
                    model.find(query)
                },
                modifier = Modifier.mapShadow(RoundedCornerShape(Radius.control)),
                busy = search == Search.Busy,
            )
        }
        if (search is Search.Done) {
            FoundPlaces(search) { place ->
                query = ""
                model.forgetSearch()
                onPick(place)
            }
        }
    }
}
