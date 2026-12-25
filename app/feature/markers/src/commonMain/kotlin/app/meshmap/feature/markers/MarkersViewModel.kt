package app.meshmap.feature.markers

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.files.PickedFile
import app.meshmap.files.compress
import app.meshmap.files.loadPicture
import app.meshmap.files.readAll
import app.meshmap.markers.Choice
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.MarkerKits
import app.meshmap.markers.SharedMarker
import app.meshmap.markers.pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Почему выбранный файл не подошёл. */
public enum class FileProblem { TooBig, NotPicture, NotKit }

public class MarkersViewModel(private val kits: MarkerKits) : ViewModel() {

    public val kit: StateFlow<MarkerKit> = kits.kit
    public val pictures: StateFlow<Map<String, ImageBitmap>> = kits.pictures().stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Метки из файла, который открыли, но ещё не добавили. */
    public val opened: StateFlow<List<SharedMarker>> = kits.opened

    /** Картинка для новой метки. */
    public val draft: StateFlow<ImageBitmap?> get() = newPicture
    public val problem: StateFlow<FileProblem?> get() = lastProblem

    private val newPicture = MutableStateFlow<ImageBitmap?>(null)
    private val lastProblem = MutableStateFlow<FileProblem?>(null)

    public fun save(kit: MarkerKit): Unit = kits.save(kit)

    public fun forgetProblem() {
        lastProblem.value = null
    }

    public fun startMarker(file: PickedFile, onReady: () -> Unit) {
        viewModelScope.launch {
            val bytes = readFile(file)
            newPicture.value = bytes?.let { withContext(Dispatchers.Default) { loadPicture(it, DRAFT_SIDE) } }
            if (newPicture.value != null) onReady() else lastProblem.value = if (bytes == null) FileProblem.TooBig else FileProblem.NotPicture
        }
    }

    /** `null`, если файл слишком большой. */
    private suspend fun readFile(file: PickedFile): ByteArray? = withContext(Dispatchers.Default) {
        try {
            file.readAll(MAX_PICTURE_BYTES)
        } catch (_: Exception) {
            // Источник файла чужой и может ответить любой ошибкой.
            ByteArray(0)
        }
    }

    public fun addMarker(title: String, picture: ImageBitmap) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.Default) { picture.compress(MarkerKits.PICTURE_BYTES) } ?: return@launch
            kits.add(title.trim().take(MAX_TITLE), bytes)
        }
    }

    public fun openKit(file: PickedFile, onReady: () -> Unit) {
        viewModelScope.launch { if (kits.open(file)) onReady() else lastProblem.value = FileProblem.NotKit }
    }

    public fun addOpened(markers: List<SharedMarker>) {
        viewModelScope.launch { markers.forEach { kits.add(it.title, it.picture) } }
    }

    public fun export(markers: List<Choice.Own>, onReady: (path: String) -> Unit) {
        viewModelScope.launch { onReady(kits.export(markers)) }
    }

    private companion object {
        const val MAX_PICTURE_BYTES = 5 * 1024 * 1024
        const val DRAFT_SIDE = 1_024
        const val MAX_TITLE = 40
    }
}
