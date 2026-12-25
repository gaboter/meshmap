package app.meshmap.server

/** Что происходит с сервером прямо сейчас. Время везде в миллисекундах Unix. */
public data class ServerStatus(
    val phase: Phase,
    /** Когда началось нынешнее: соединились или потеряли связь. */
    val since: Long,
    /** Пробуем соединиться прямо сейчас. Между попытками `false`. */
    val trying: Boolean = false,
    /** Сервер рядом, в той же сети Wi-Fi. */
    val local: Boolean = false,
    /** Туда и обратно, мс. */
    val delay: Int? = null,
    val sentAt: Long? = null,
    val receivedAt: Long? = null,
    val sentBytes: Long = 0,
    val receivedBytes: Long = 0,
    /** Последний обрыв. */
    val brokenAt: Long? = null,
    /** Номера игроков, чьи телефоны подключены к серверу сами. */
    val phones: Set<Long> = emptySet(),
) {
    public enum class Phase { Connecting, Online, Lost }

    public val exchangedAt: Long? get() = maxOf(sentAt ?: 0, receivedAt ?: 0).takeIf { it > 0 }

    public fun quality(now: Long): ServerQuality = when {
        phase != Phase.Online || now - (receivedAt ?: since) > SILENCE_MS -> ServerQuality.None
        (delay ?: 0) > SLOW_MS || now - (brokenAt ?: 0) < BREAK_MS -> ServerQuality.Weak
        else -> ServerQuality.Good
    }

    private companion object {
        const val SLOW_MS = 300
        const val BREAK_MS = 60_000L
        const val SILENCE_MS = 30_000L
    }
}

public enum class ServerQuality { Good, Weak, None }
