package app.meshmap.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
public actual fun rememberFilePicker(kind: FileKind, onPicked: (PickedFile) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val current by rememberUpdatedState(onPicked)
    val onUri = { uri: Uri? -> if (uri != null) current(UriFile(context, uri)) }
    val folders = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onUri)
    val gallery = rememberLauncherForActivityResult(OpenGallery, onUri)
    return {
        when (kind) {
            // У файлов карт нет общего типа, поэтому показываем все.
            FileKind.Any -> folders.launch(arrayOf("*/*"))
            FileKind.Picture -> folders.launch(arrayOf("image/*"))
            FileKind.Photo -> try {
                gallery.launch(Unit)
            } catch (_: ActivityNotFoundException) {
                folders.launch(arrayOf("image/*"))
            }
        }
    }
}

/** Доступ к выбранному снимку система даёт вместе с ответом, отдельное разрешение не нужно. */
private object OpenGallery : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data
}

@Composable
public actual fun rememberFileSharer(): (path: String) -> Unit {
    val context = LocalContext.current
    return { path ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
public actual fun rememberTextSharer(): (text: String) -> Unit {
    val context = LocalContext.current
    return { text ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null))
    }
}

private class UriFile(private val context: Context, private val uri: Uri) : PickedFile {
    override val name: String
    override val size: Long?

    init {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val (foundName, foundSize) = context.contentResolver.query(uri, columns, null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) to (if (row.isNull(1)) null else row.getLong(1)) else null
        } ?: (null to null)
        name = foundName ?: uri.lastPathSegment.orEmpty()
        size = foundSize
    }

    override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Файл не открывается")
        stream.use {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = it.read(buffer)
                if (count < 0 || !onChunk(buffer, count)) return
            }
        }
    }
}
