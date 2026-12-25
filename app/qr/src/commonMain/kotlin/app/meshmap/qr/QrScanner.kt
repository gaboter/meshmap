package app.meshmap.qr

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Картинка с камеры. [onCode] вызывается на каждый прочитанный код, в том числе повторно. */
@Composable
public expect fun QrScanner(onCode: (String) -> Unit, modifier: Modifier = Modifier)

/** Доступ к камере. [request] спрашивает игрока или открывает настройки, если он уже отказал. */
public class CameraAccess(public val granted: Boolean, public val request: () -> Unit)

@Composable
public expect fun rememberCameraAccess(): CameraAccess
