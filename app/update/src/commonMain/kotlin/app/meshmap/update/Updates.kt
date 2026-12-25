package app.meshmap.update

/** Версия приложения, которую можно скачать. */
public data class Release(
    val version: String,
    val url: String,
    val bytes: Long,
    /** `null`, если GitHub её не сообщил. */
    val sha256: String?,
)

public sealed interface Checked {
    public data class Found(val release: Release) : Checked
    public data object Latest : Checked

    /** Нет интернета, или GitHub ответил не то. */
    public data object NoAnswer : Checked
}

public sealed interface Downloaded {
    /** [path]: проверенный файл, его можно ставить. */
    public data class Ready(val path: String) : Downloaded
    public data object Failed : Downloaded

    /** Скачалось не то, что обещали. Файл уже удалён. */
    public data object Broken : Downloaded
}

/** Новые версии приложения. Само ничего не проверяет и не скачивает, только когда попросит игрок. */
public interface Updates {
    /** Версия, которая стоит сейчас. */
    public val installed: String

    public suspend fun check(): Checked

    /** Если эта версия уже скачана, второй раз не качает. [onProgress] получает долю от 0 до 1 в любом потоке. */
    public suspend fun download(release: Release, onProgress: (Float) -> Unit): Downloaded

    /** Путь к версии, которую скачали раньше, но ещё не поставили. */
    public suspend fun ready(): String?
}
