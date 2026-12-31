package app.meshmap.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.use
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject

@Composable
public actual fun rememberFilePicker(kind: FileKind, onPicked: (PickedFile) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onPicked)
    return remember(kind) {
        {
            when (kind) {
                FileKind.Any, FileKind.Picture -> openFolders(kind) { current(it) }
                FileKind.Photo -> openGallery { current(it) }
            }
        }
    }
}

@Composable
public actual fun rememberFileSharer(): (path: String) -> Unit = { share(NSURL.fileURLWithPath(it)) }

@Composable
public actual fun rememberTextSharer(): (text: String) -> Unit = { share(it) }

private fun share(item: Any) = Stage.show(UIActivityViewController(listOf(item), applicationActivities = null))

private val scope = MainScope()

/** Система отдаёт копию во временной папке, поэтому разрешение на сам файл не нужно. */
private fun openFolders(kind: FileKind, onPicked: (PickedFile) -> Unit) {
    // У файлов карт нет общего типа, поэтому показываем все.
    val type = if (kind == FileKind.Picture) UTTypeImage else UTTypeItem
    val listener = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            val path = (didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.path?.toPath() ?: return
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    if (kind == FileKind.Picture) makeReadableEverywhere(path)
                    CopiedFile(path.name, path)
                }
                onPicked(file)
            }
        }
    }
    val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(type), asCopy = true)
    picker.delegate = listener
    Stage.show(picker, listener)
}

/** Галерею показывает сама система и отдаёт только выбранный снимок, поэтому разрешение не нужно. */
private fun openGallery(onPicked: (PickedFile) -> Unit) {
    val listener = object : NSObject(), PHPickerViewControllerDelegateProtocol {
        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, completion = null)
            val provider = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider ?: return
            provider.loadFileRepresentationForTypeIdentifier(UTTypeImage.identifier) { url, _ ->
                // Файл исчезнет, как только мы выйдем отсюда. Не скачался из iCloud: читатель увидит, что файл не открывается.
                val file = CopiedFile(provider.suggestedName ?: url?.lastPathComponent.orEmpty(), keep(url?.path?.toPath()))
                scope.launch { onPicked(file) }
            }
        }
    }
    val picker = PHPickerViewController(PHPickerConfiguration().apply { filter = PHPickerFilter.imagesFilter() })
    picker.delegate = listener
    Stage.show(picker, listener)
}

private fun keep(source: Path?): Path {
    val copy = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "picked-${NSUUID().UUIDString}"
    try {
        source?.let { FileSystem.SYSTEM.copy(it, copy) }
    } catch (_: IOException) {
        // Нет места. О том, что файл не открывается, скажет чтение.
    }
    return copy
}

/** Копия выбранного файла. Удаляется, когда больше никому не нужна: карты бывают большими. */
@OptIn(ExperimentalNativeApi::class)
private class CopiedFile(override val name: String, private val path: Path) : PickedFile {
    override val size: Long? = FileSystem.SYSTEM.metadataOrNull(path)?.size

    @Suppress("unused")
    private val cleaner = createCleaner(path) {
        try {
            FileSystem.SYSTEM.delete(it)
        } catch (_: IOException) {
            // Временную папку система чистит и сама.
        }
    }

    override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
        FileSystem.SYSTEM.source(path).buffer().use { source ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = source.read(buffer)
                if (count < 0 || !onChunk(buffer, count)) return
            }
        }
    }
}
