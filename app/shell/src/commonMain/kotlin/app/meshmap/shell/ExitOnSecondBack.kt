package app.meshmap.shell

import androidx.compose.runtime.Composable

/**
 * Случайное «назад» на первом экране не закрывает приложение: нужно второе, пока видно сообщение. [say] его показывает.
 * На iPhone «назад» приложение не закрывает, поэтому там ничего не происходит.
 */
@Composable
internal expect fun ExitOnSecondBack(say: (String) -> Unit = LocalNotices.current::say)
