package app.meshmap.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** На компьютере камеры нет: вместо картинки серое поле. */
@Composable
public actual fun QrScanner(onCode: (String) -> Unit, modifier: Modifier) {
    Box(modifier.background(Color.DarkGray))
}

@Composable
public actual fun rememberCameraAccess(): CameraAccess = CameraAccess(granted = true, request = {})
