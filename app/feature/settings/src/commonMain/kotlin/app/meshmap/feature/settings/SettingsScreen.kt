package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Size
import app.meshmap.design.Spinner
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.engine.Recording

/** Разделы настроек. */
public enum class Section { Maps, Tracks, Markers, Squad, Server, Interface }

/** Разделы крупнее обычных строк, а рядом с открытым разделом ниже: так их видно больше. */
private val ROW = 84.dp
private val LOW_ROW = 64.dp

/** Что написано под названием раздела. */
@Immutable
public data class SectionNotes(
    val map: String?,
    val recording: Recording,
    /** `null` в режиме «Только карта»: ни отряда, ни сервера там нет. */
    val squad: String?,
    /** Имя подключённого сервера. */
    val server: String?,
)

@Composable
public fun SettingsScreen(
    notes: SectionNotes,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    onOpen: (Section) -> Unit,
    onLeaveSolo: () -> Unit,
    onTurnOff: () -> Unit,
    onBack: () -> Unit,
) {
    Screen("Настройки", onBack, action = { UpdateButton(checkingUpdate, onCheckUpdate) }) {
        ScrollColumn { Sections(notes, selected = null, onOpen, onLeaveSolo, onTurnOff) }
    }
}

/** В горизонтальном виде разделы всегда видны слева, а [content] выбранного справа. */
@Composable
public fun SettingsFrame(
    selected: Section,
    notes: SectionNotes,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    onOpen: (Section) -> Unit,
    onLeaveSolo: () -> Unit,
    onTurnOff: () -> Unit,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!isLandscape()) return content()
    SplitScreen(
        side = {
            Header("Настройки", onBack, action = { UpdateButton(checkingUpdate, onCheckUpdate) })
            ScrollColumn { Sections(notes, selected, onOpen, onLeaveSolo, onTurnOff) }
        },
        pane = content,
    )
}

/** Без подложки, чтобы не спорить с разделами. Пока проверяем, стрелки крутятся и нажать нельзя. */
@Composable
private fun UpdateButton(checking: Boolean, onClick: () -> Unit) {
    if (checking) {
        Box(Modifier.size(Size.touch).semantics { contentDescription = "Проверяем обновление" }, contentAlignment = Alignment.Center) {
            Spinner(Modifier.size(Size.iconLarge))
        }
    } else {
        IconButton(Glyph.Refresh, "Проверить обновление", onClick, color = Color.Transparent)
    }
}

@Composable
private fun Sections(notes: SectionNotes, selected: Section?, onOpen: (Section) -> Unit, onLeaveSolo: () -> Unit, onTurnOff: () -> Unit) {
    val rowHeight = if (isLandscape()) LOW_ROW else ROW
    val solo = notes.squad == null
    Section.entries.forEach { section ->
        when {
            solo && section == Section.Squad -> ListRow(
                "На первый экран", minHeight = rowHeight, onClick = onLeaveSolo,
                leading = { Icon(Glyph.Home) },
            )
            solo && section == Section.Server -> Unit
            else -> SectionRow(section, notes, rowHeight, section == selected) { onOpen(section) }
        }
    }
    TurnOff(solo, onTurnOff)
}

@Composable
private fun TurnOff(solo: Boolean, onTurnOff: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    WideButton("Выключить приложение", { asking = true }, glyph = Glyph.Power, large = true)
    if (asking) {
        val text = if (solo) "Чтобы вернуться, откройте его снова." else "Вы пропадёте с карты отряда, пока не откроете его снова. Из отряда вы не выйдете."
        Dialog("Выключить приложение?", text, "Выключить", onTurnOff, { asking = false }, danger = true)
    }
}

@Composable
private fun SectionRow(section: Section, notes: SectionNotes, height: Dp, selected: Boolean, onClick: () -> Unit) {
    val colors = MeshmapTheme.colors
    val failed = section == Section.Tracks && notes.recording.failed
    val place = remember { BringIntoViewRequester() }
    // На невысоком экране выбранный раздел может оказаться ниже края.
    if (selected) {
        LaunchedEffect(Unit) {
            repeat(2) { withFrameNanos {} } // Место строки известно только после первого кадра.
            place.bringIntoView()
        }
    }
    ListRow(
        title = section.title,
        modifier = Modifier.bringIntoViewRequester(place),
        note = when (section) {
            Section.Maps -> notes.map
            Section.Tracks -> if (failed) "Не пишется: нет места" else "Запись идёт".takeIf { notes.recording.on }
            Section.Squad -> notes.squad
            Section.Server -> notes.server ?: "Не подключён"
            Section.Markers, Section.Interface -> null
        },
        noteColor = if (failed) colors.enemy else colors.textSecondary,
        selected = selected,
        minHeight = height,
        onClick = onClick,
        leading = { Icon(section.glyph, color = if (selected) colors.textOnActive else colors.text) },
    )
}

private val Section.glyph: Glyph
    get() = when (this) {
        Section.Maps -> Glyph.Map
        Section.Tracks -> Glyph.Trail
        Section.Markers -> Glyph.Marker
        Section.Squad -> Glyph.People
        Section.Server -> Glyph.Server
        Section.Interface -> Glyph.Letters
    }

private val Section.title: String
    get() = when (this) {
        Section.Maps -> "Карта"
        Section.Tracks -> "Треки"
        Section.Markers -> "Метки"
        Section.Squad -> "Отряд"
        Section.Server -> "Сервер"
        Section.Interface -> "Интерфейс"
    }
