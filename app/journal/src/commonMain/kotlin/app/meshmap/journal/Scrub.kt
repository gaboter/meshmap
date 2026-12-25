package app.meshmap.journal

private const val HIDDEN = "[скрыто]"

/** Код отряда, ссылка с кодом, координаты и всё, что похоже на ключ в Base64. */
private val SECRETS = listOf(
    Regex("""MESHMAP\d*:\S*"""),
    Regex("""\w+://\S*#\S*"""),
    Regex("""-?\d{1,3}\.\d{4,}"""),
    Regex("""[A-Za-z0-9+/_=-]{40,}"""),
)

/** Текст чужой ошибки может содержать что угодно, поэтому через это проходит каждая строка журнала. */
internal fun scrub(text: String): String = SECRETS.fold(text) { result, secret -> result.replace(secret, HIDDEN) }
