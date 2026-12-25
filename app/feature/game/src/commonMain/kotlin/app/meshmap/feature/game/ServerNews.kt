package app.meshmap.feature.game

import app.meshmap.engine.Game

/** Что сказать, если товарищ подключил отряд к серверу. `null`: новостей нет или сервер подключил я сам. */
internal fun serverNews(before: Game?, after: Game?): String? {
    val server = after?.server ?: return null
    // Когда игра только открылась, её сервер не новость.
    if (before?.id != after.id || before.server?.card?.id == server.card.id || server.sharedBy == after.me) return null
    val name = "«${server.card.name}»"
    val author = after.people.find { it.id == server.sharedBy }?.callsign?.ifBlank { null }
    return if (author == null) "Отряд подключён к серверу $name" else "$author подключил отряд к серверу $name"
}
