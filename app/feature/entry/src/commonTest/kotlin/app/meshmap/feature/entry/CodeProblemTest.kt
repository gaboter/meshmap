package app.meshmap.feature.entry

import app.meshmap.engine.CodeContent
import app.meshmap.engine.Refusal
import app.meshmap.engine.ServerCard
import kotlin.test.Test
import kotlin.test.assertEquals

class CodeProblemTest {
    private val computer = ServerCard("1", "Штаб", listOf("http://192.168.1.20:47800"), "")

    private fun content(squad: String?, server: ServerCard?) = CodeContent(squad, thisSquad = false, ended = false, server)

    @Test
    fun computerWithoutSquadIsExplained() {
        assertEquals(CodeProblem.LonelyComputer, explain(Refusal.NotAnInvite, content(squad = null, computer)))
    }

    @Test
    fun otherCodesKeepTheirReason() {
        assertEquals(CodeProblem.NotSquad, explain(Refusal.NotAnInvite, null))
        assertEquals(CodeProblem.GameEnded, explain(Refusal.GameEnded, content("Север", computer)))
        assertEquals(CodeProblem.NewerVersion, explain(Refusal.NewerVersion, null))
    }
}
