package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.ProgressRow
import app.meshmap.design.SheetDialog
import app.meshmap.design.SheetHeader
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.Spinner
import app.meshmap.design.WideButton
import app.meshmap.design.formatSize
import app.meshmap.update.Release

/** Справка: что это за приложение, какая версия стоит и есть ли новее. Видна, пока [state] не [UpdateState.Idle]. */
@Composable
public fun HelpDialog(
    version: String,
    state: UpdateState,
    onCheck: () -> Unit,
    onDownload: (Release) -> Unit,
    onCancelDownload: () -> Unit,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (state == UpdateState.Idle || state is UpdateState.Ready) return
    // Скачивание прерывает только крестик: случайное нажатие мимо окна ничего не делает.
    SheetDialog(
        onDismiss = { if (state !is UpdateState.Downloading) onDismiss() },
        header = { SheetHeader("meshmap", onDismiss, note = "Версия $version") },
        draggable = false,
    ) {
        Column(Modifier.padding(top = Space.m), Arrangement.spacedBy(Space.l)) {
            Label(ABOUT, color = MeshmapTheme.colors.textSecondary, maxLines = 8)
            UpdateRow(state, onCancelDownload)
            when (state) {
                UpdateState.NoAnswer -> WideButton("Проверить ещё раз", onCheck, glyph = Glyph.Refresh)
                is UpdateState.Found -> WideButton("Установить обновление", { onDownload(state.release) }, glyph = Glyph.Download, primary = true)
                is UpdateState.Failed -> WideButton("Повторить", { onDownload(state.release) }, glyph = Glyph.Refresh)
                UpdateState.NotAllowed -> WideButton("Открыть настройки", onAllow, primary = true)
                else -> Unit
            }
        }
    }
}

private const val ABOUT = "Карта отряда для игры без интернета. Телефоны по Bluetooth передают друг другу, кто где находится, и общие метки. " +
    "Чем больше своих вокруг, тем дальше достаёт связь."

@Composable
private fun UpdateRow(state: UpdateState, onCancelDownload: () -> Unit) {
    when (state) {
        UpdateState.Checking -> Status("Проверяем обновление") { Spinner() }
        UpdateState.Latest -> Status("Установлена последняя версия", Glyph.Done, color = MeshmapTheme.colors.good)
        UpdateState.NoAnswer -> Status("Не удалось проверить", Glyph.NoInternet, "Нужен интернет")
        is UpdateState.Found ->
            Status("Вышла версия ${state.release.version}", Glyph.Download, "${formatSize(state.release.bytes)}. Отряд, карты и треки останутся")
        is UpdateState.Downloading -> {
            val size = state.release.bytes
            ProgressRow(
                title = "Скачиваем версию ${state.release.version}",
                note = "${formatSize((size * state.progress).toLong())} из ${formatSize(size)}",
                progress = state.progress,
                onCancel = onCancelDownload,
                leading = { Icon(Glyph.Download) },
            )
        }
        is UpdateState.Failed ->
            if (state.broken) {
                Status("Файл не прошёл проверку", Glyph.Close, "Он удалён, приложение осталось прежним")
            } else {
                Status("Не удалось скачать", Glyph.NoInternet, "Проверьте интернет и свободное место")
            }
        UpdateState.NotAllowed -> Status("Установка не разрешена", Glyph.Close, "Разрешите meshmap устанавливать приложения")
        UpdateState.Idle, is UpdateState.Ready -> Unit
    }
}

@Composable
private fun Status(title: String, glyph: Glyph, note: String? = null, color: Color = MeshmapTheme.colors.text) =
    Status(title, note) { Icon(glyph, color = color) }

@Composable
private fun Status(title: String, note: String? = null, leading: @Composable () -> Unit) =
    ListRow(title, note = note, minHeight = Size.touch, leading = leading)
