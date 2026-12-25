package app.meshmap.feature.tracks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.ButtonRowPadding
import app.meshmap.design.Caption
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.RecordButton
import app.meshmap.design.Screen
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.SwitchRow
import app.meshmap.design.clipSwiped
import app.meshmap.design.formatDuration
import app.meshmap.design.formatLength
import app.meshmap.design.formatMoment
import app.meshmap.design.isLandscape
import app.meshmap.design.rememberClock
import app.meshmap.design.scrollbar
import app.meshmap.engine.Recording
import app.meshmap.engine.TrackCard

@Composable
public fun TracksScreen(model: TracksViewModel, onOpen: (TrackCard) -> Unit, onBack: () -> Unit) {
    val snapshot = model.snapshot.collectAsStateWithLifecycle().value ?: return
    val switches = @Composable {
        RecordingRow(snapshot.recording, model::record)
        snapshot.game?.let { game ->
            SwitchRow("Мой след", game.myTrailOn, model::watchMyTrail)
            if (!game.solo) SwitchRow("Следы своих", game.trailsOn, model::watchTrails)
        }
    }
    val records = @Composable { Records(snapshot.tracks, onOpen, onDelete = { model.delete(it.id) }) }
    Screen("Треки", onBack) {
        if (isLandscape()) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(Space.s)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.s)) { switches() }
                Column(Modifier.weight(1f)) { records() }
            }
        } else {
            switches()
            records()
        }
    }
}

@Composable
private fun RecordingRow(recording: Recording, onRecord: (Boolean) -> Unit) {
    val now by rememberClock()
    val started = recording.startedAt
    val writing = recording.on && !recording.failed
    ListRow(
        title = when {
            writing -> "Идёт запись"
            recording.failed -> "Запись остановилась"
            else -> "Записать трек"
        },
        note = when {
            recording.failed -> "Нет места на телефоне"
            !recording.on -> null
            started == null -> "Ждём GPS"
            else -> summary(now - started, recording.meters)
        },
        noteColor = if (recording.failed) MeshmapTheme.colors.enemy else MeshmapTheme.colors.textSecondary,
        padding = ButtonRowPadding,
        trailing = { RecordButton(writing, onRecord) },
    )
}

@Composable
private fun Records(tracks: List<TrackCard>, onOpen: (TrackCard) -> Unit, onDelete: (TrackCard) -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRow() }
    var deleting by remember { mutableStateOf<TrackCard?>(null) }
    Caption("Записи")
    if (tracks.isEmpty()) Empty("Записей нет", glyph = Glyph.Trail)
    LazyColumn(Modifier.fillMaxWidth().clipSwiped().scrollbar(list), list, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(tracks, key = { it.id }) { track ->
            SwipeRow(track.id, swiped, onDelete = { deleting = track }) {
                ListRow(formatMoment(track.startedAt), note = track.summary, onClick = { onOpen(track) })
            }
        }
    }
    deleting?.let { track ->
        Dialog(
            title = "Удалить запись ${formatMoment(track.startedAt)}?",
            text = null,
            confirm = "Удалить",
            onConfirm = { onDelete(track); deleting = null },
            onDismiss = { deleting = null },
            danger = true,
        )
    }
}

internal val TrackCard.summary: String get() = summary(endedAt - startedAt, meters)

private fun summary(ms: Long, meters: Double) = "${formatDuration(ms)}, ${formatLength(meters)}"
