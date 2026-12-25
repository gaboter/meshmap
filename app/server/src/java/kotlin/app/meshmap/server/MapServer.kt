package app.meshmap.server

import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException

/** Карты на сервере отряда. */
public interface MapServer {
    public val status: StateFlow<ServerStatus?>
    public val files: StateFlow<List<ServerFile>>

    /**
     * Дописывает карту в [into] целыми частями и сообщает, сколько байт уже пришло, вместе с недописанной частью.
     * После обрыва следующий вызов продолжает с недостающей части. Отпечаток не сверяет.
     */
    public suspend fun download(file: ServerFile, into: File, onProgress: (bytes: Long) -> Unit)
}

/** Сервер просит зайти через [waitMs]. */
public class ServerBusy(public val waitMs: Long) : IOException("Сервер занят")
