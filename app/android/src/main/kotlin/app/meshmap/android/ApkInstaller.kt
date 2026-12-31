package app.meshmap.android

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.FileProvider
import app.meshmap.shell.UpdateInstaller
import java.io.File

/**
 * Открывает системную установку новой версии. Ставить ли её и разрешать ли это вообще, решает игрок.
 * [onAsked] получает его ответ, когда он вернулся из настроек.
 */
internal class ApkInstaller(private val activity: ComponentActivity, private val onAsked: (allowed: Boolean) -> Unit) : UpdateInstaller {

    private val settings = activity.registerForActivityResult(StartActivityForResult()) { onAsked(isAllowed) }

    private val isAllowed get() = activity.packageManager.canRequestPackageInstalls()

    override fun install(path: String) {
        if (!isAllowed) {
            val us = Uri.fromParts("package", activity.packageName, null)
            settings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, us))
            return
        }
        val file = FileProvider.getUriForFile(activity, "${activity.packageName}.files", File(path))
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(file, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
