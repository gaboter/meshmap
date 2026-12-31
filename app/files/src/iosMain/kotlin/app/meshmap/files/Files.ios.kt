package app.meshmap.files

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

@Composable
public actual fun rememberFilePicker(kind: FileKind, onPicked: (PickedFile) -> Unit): () -> Unit = TODO()

@Composable
public actual fun rememberFileSharer(): (path: String) -> Unit = TODO()

@Composable
public actual fun rememberTextSharer(): (text: String) -> Unit = TODO()

public actual fun loadPicture(path: String, maxSide: Int): ImageBitmap? = TODO()

public actual fun loadPicture(bytes: ByteArray, maxSide: Int): ImageBitmap? = TODO()

public actual fun ImageBitmap.compress(maxBytes: Int): ByteArray? = TODO()
