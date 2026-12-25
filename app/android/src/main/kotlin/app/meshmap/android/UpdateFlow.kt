package app.meshmap.android

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.feature.settings.UpdateDialog
import app.meshmap.feature.settings.UpdateState
import app.meshmap.feature.settings.UpdateViewModel

/** Всё, что происходит после кнопки «Проверить обновление»: короткий ответ, вопрос, скачивание и установка. */
@Composable
internal fun UpdateFlow(model: UpdateViewModel, installer: UpdateInstaller) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        fun answer(text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        when (val current = state) {
            UpdateState.Latest -> answer(R.string.update_latest)
            UpdateState.NoAnswer -> answer(R.string.update_no_answer)
            is UpdateState.Ready -> installer.install(current.path)
            else -> return@LaunchedEffect
        }
        model.dismiss()
    }
    UpdateDialog(state, model::download, model::continueInstall, model::dismiss)
}
