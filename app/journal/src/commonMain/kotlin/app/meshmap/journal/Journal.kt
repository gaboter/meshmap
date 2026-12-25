package app.meshmap.journal

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Журнал работы и ошибок. Строки описаны в `docs/SERVER_PROTOCOL.md`.
 *
 * Координаты, код отряда и ключи сюда не пишем. На всякий случай журнал сам вычёркивает всё похожее.
 */
public interface Journal {
    /** Можно вызывать из любого потока: диск вызвавшего не задерживает. */
    public fun write(level: Level, part: Part, event: String, text: String, data: Map<String, String> = emptyMap())

    /** Ничего не записывает. Для тестов и просмотра экранов. */
    public object Silent : Journal {
        override fun write(level: Level, part: Part, event: String, text: String, data: Map<String, String>): Unit = Unit
    }
}

@Serializable
public enum class Level {
    @SerialName("info") Info,
    @SerialName("warn") Warn,
    @SerialName("error") Error,
}

/** Часть приложения, где это случилось. */
@Serializable
public enum class Part {
    @SerialName("app") App,
    @SerialName("gps") Gps,
    @SerialName("bluetooth") Bluetooth,
    @SerialName("core") Core,
    @SerialName("server") Server,
    @SerialName("screen") Screen,
    @SerialName("maps") Maps,
}

/** [event]: короткое постоянное имя, по нему ищут. [text]: что случилось, для человека. */
public fun Journal.info(part: Part, event: String, text: String, vararg data: Pair<String, Any?>): Unit =
    write(Level.Info, part, event, text, data.toStrings())

public fun Journal.warn(part: Part, event: String, text: String, vararg data: Pair<String, Any?>): Unit =
    write(Level.Warn, part, event, text, data.toStrings())

public fun Journal.error(part: Part, event: String, text: String, error: Throwable, vararg data: Pair<String, Any?>): Unit =
    write(Level.Error, part, event, text, data.toStrings() + ("error" to error.stackTraceToString().take(MAX_STACK)))

private const val MAX_STACK = 6_000

private fun Array<out Pair<String, Any?>>.toStrings() = associate { (name, value) -> name to value.toString() }

@Serializable
internal data class Line(
    val at: Long,
    val level: Level,
    val part: Part,
    val event: String,
    val text: String,
    val data: Map<String, String>? = null,
)
