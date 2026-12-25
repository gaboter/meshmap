package app.meshmap.feature.server

import app.meshmap.engine.CodeContent
import app.meshmap.engine.Game
import app.meshmap.session.ServerRefusal

/** Что сейчас происходит с кодом или ссылкой. Без ответа игрока код ничего не меняет. */
public sealed interface LinkRequest {
    /** Войти в этот отряд? */
    public data class Join(val code: String, val squad: String) : LinkRequest

    /** Подключить отряд к этому компьютеру? [instead]: имя сервера, который он заменит. */
    public data class Connect(val code: String, val server: String, val instead: String?) : LinkRequest

    public data class Connecting(val server: String) : LinkRequest

    /** [code] можно попробовать ещё раз. */
    public data class Failed(val problem: LinkProblem, val code: String) : LinkRequest
}

public enum class LinkProblem {
    /** Вообще не код meshmap. */
    NotACode,

    /** Код отряда, а нужен сервер. */
    NoServer,
    OtherSquad,
    GameEnded,

    /** Компьютер без отряда, а у меня отряда тоже нет. */
    LonelyComputer,
    NoAnswer,
}

/** О чём спросить игрока, когда пришёл такой код. */
internal fun requestFor(code: String, content: CodeContent?, game: Game?): LinkRequest {
    val squad = game?.takeUnless { it.solo }
    val name = content?.squad
    val server = content?.server
    fun failed(problem: LinkProblem) = LinkRequest.Failed(problem, code)
    return when {
        content == null -> failed(LinkProblem.NotACode)
        content.ended -> failed(LinkProblem.GameEnded)
        // Своим новым кодом возвращаются и в тот отряд, где сменился старый.
        squad == null || (squad.lockedOut && content.thisSquad) ->
            if (name == null) failed(LinkProblem.LonelyComputer) else LinkRequest.Join(code, name)
        name != null && !content.thisSquad -> failed(LinkProblem.OtherSquad)
        server == null -> failed(LinkProblem.NoServer)
        else -> LinkRequest.Connect(code, server.name, squad.server?.card?.takeIf { it.id != server.id }?.name)
    }
}

internal fun problemOf(refusal: ServerRefusal): LinkProblem = when (refusal) {
    ServerRefusal.NotAServer -> LinkProblem.NoServer
    ServerRefusal.OtherSquad -> LinkProblem.OtherSquad
    ServerRefusal.NoAnswer -> LinkProblem.NoAnswer
}

/** Ссылку часто копируют вместе с сообщением, в котором она пришла. */
internal fun linkIn(text: String): String = text.split(Regex("""\s+""")).find { '#' in it } ?: text.trim()
