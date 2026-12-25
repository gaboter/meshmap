package app.meshmap.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.feature.settings.HelpDialog
import app.meshmap.feature.settings.UpdateState
import app.meshmap.feature.settings.UpdateViewModel

/** Справка поверх любого экрана и установка новой версии, когда она скачалась. */
@Composable
internal fun UpdateFlow(model: UpdateViewModel, installer: UpdateInstaller) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        (state as? UpdateState.Ready)?.let {
            installer.install(it.path)
            model.dismiss()
        }
    }
    HelpDialog(
        version = model.installed,
        state = state,
        onCheck = model::check,
        onDownload = model::download,
        onCancelDownload = model::cancelDownload,
        onAllow = model::continueInstall,
        onDismiss = model::dismiss,
    )
}
