package app.meshmap.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.feature.settings.HelpDialog
import app.meshmap.feature.settings.UpdateState
import app.meshmap.feature.settings.UpdateViewModel

/** Открывает установку новой версии. Ставить ли её, решает игрок. */
public interface UpdateInstaller {
    /** [path]: то, что вернул [app.meshmap.update.Updates.download]. */
    public fun install(path: String)
}

/** Справка поверх любого экрана и установка новой версии, когда она скачалась. */
@Composable
public fun UpdateFlow(model: UpdateViewModel, installer: UpdateInstaller) {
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
