package app.meshmap.feature.server

import app.meshmap.engine.CodeContent
import app.meshmap.engine.Game
import app.meshmap.engine.Server
import app.meshmap.engine.ServerCard
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkRequestTest {
    private fun card(id: String, name: String = "Штаб") = ServerCard(id, name, emptyList(), "")

    private fun game(solo: Boolean = false, server: ServerCard? = null, lockedOut: Boolean = false) = Game(
        id = 1, name = "Север", solo = solo, code = "", me = 1, lockedOut = lockedOut, players = emptyList(), markers = emptyList(),
        server = server?.let { Server(it, "", shared = true) },
    )

    private fun content(squad: String? = "Север", mine: Boolean = true, ended: Boolean = false, server: ServerCard? = card("a")) =
        CodeContent(squad, mine, ended, server)

    private fun ask(content: CodeContent?, game: Game?) = requestFor("code", content, game)
    private fun failed(problem: LinkProblem) = LinkRequest.Failed(problem, "code")

    @Test
    fun withoutASquadTheLinkLeadsIntoIt() {
        val join = LinkRequest.Join("code", "Север")
        assertEquals(join, ask(content(mine = false), null))
        assertEquals(join, ask(content(mine = false), game(solo = true)))
        assertEquals(failed(LinkProblem.LonelyComputer), ask(content(squad = null, mine = false), null))
    }

    @Test
    fun inTheSameSquadItOffersTheServer() {
        val connect = LinkRequest.Connect("code", "Штаб", instead = null)
        assertEquals(connect, ask(content(), game()))
        assertEquals(connect, ask(content(squad = null, mine = false), game()))
        assertEquals(connect, ask(content(), game(server = card("a"))))
        assertEquals(connect.copy(instead = "База"), ask(content(), game(server = card("b", "База"))))
        assertEquals(failed(LinkProblem.NoServer), ask(content(server = null), game()))
    }

    @Test
    fun badCodesAreExplained() {
        assertEquals(failed(LinkProblem.NotACode), ask(null, game()))
        assertEquals(failed(LinkProblem.GameEnded), ask(content(ended = true), null))
        assertEquals(failed(LinkProblem.OtherSquad), ask(content(mine = false), game()))
    }

    @Test
    fun theOneWhoMissedTheNewCodeComesBackByLink() {
        assertEquals(LinkRequest.Join("code", "Север"), ask(content(), game(lockedOut = true)))
    }

    @Test
    fun linkIsFoundInsideAMessage() {
        assertEquals("https://a.b/#MM~x", linkIn("Заходи:\nhttps://a.b/#MM~x и не опаздывай"))
        assertEquals("MM1:abc", linkIn(" MM1:abc\n"))
    }
}
