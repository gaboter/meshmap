package app.meshmap.feature.settings

import androidx.compose.runtime.Composable
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.ProgressDialog
import app.meshmap.design.formatSize
import app.meshmap.update.Release

/** Вопросы и ошибки на пути к новой версии. Короткие ответы без вопроса показывает само приложение. */
@Composable
public fun UpdateDialog(state: UpdateState, onDownload: (Release) -> Unit, onAllow: () -> Unit, onDismiss: () -> Unit) {
    when (state) {
        is UpdateState.Found -> Dialog(
            title = "Вышла версия ${state.release.version}",
            text = formatSize(state.release.bytes),
            confirm = "Скачать",
            onConfirm = { onDownload(state.release) },
            onDismiss = onDismiss,
            glyph = Glyph.Download,
        )
        is UpdateState.Downloading -> {
            val size = state.release.bytes
            ProgressDialog(
                title = "Версия ${state.release.version}",
                note = "${formatSize((size * state.progress).toLong())} из ${formatSize(size)}",
                progress = state.progress,
                onCancel = onDismiss,
            )
        }
        is UpdateState.Failed -> Dialog(
            title = if (state.broken) "Файл не прошёл проверку" else "Не удалось скачать",
            text = if (state.broken) "Он удалён, приложение осталось прежним." else "Проверьте интернет и свободное место.",
            confirm = "Попробовать ещё раз",
            onConfirm = { onDownload(state.release) },
            onDismiss = onDismiss,
        )
        UpdateState.NotAllowed -> Dialog(
            title = "Установка не разрешена",
            text = "Разрешите meshmap устанавливать приложения.",
            confirm = "Открыть настройки",
            onConfirm = onAllow,
            onDismiss = onDismiss,
        )
        UpdateState.Idle, UpdateState.Checking, UpdateState.Latest, UpdateState.NoAnswer, is UpdateState.Ready -> Unit
    }
}
