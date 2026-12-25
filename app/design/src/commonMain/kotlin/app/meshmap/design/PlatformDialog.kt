package app.meshmap.design

import androidx.compose.runtime.Composable

/** Окно поверх всего экрана вместе с системными полосами, даже если его открыли из узкой колонки. */
@Composable
internal expect fun PlatformDialog(onDismiss: () -> Unit, content: @Composable () -> Unit)
