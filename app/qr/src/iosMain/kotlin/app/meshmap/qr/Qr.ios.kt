package app.meshmap.qr

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

internal actual fun encodeQr(text: String): QrMatrix = TODO()

internal actual fun decodeQr(picture: ImageBitmap): String? = TODO()

@Composable
public actual fun QrScanner(onCode: (String) -> Unit, modifier: Modifier): Unit = TODO()

@Composable
public actual fun rememberCameraAccess(): CameraAccess = TODO()
