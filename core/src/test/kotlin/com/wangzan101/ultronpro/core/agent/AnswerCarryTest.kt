package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerCarryTest {
    private val table = "|\n|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------"

    @Test fun shortNoteIsNotABody() {
        assertTrue(!AnswerCarry.isBody("I'll open the download page first"))
        assertTrue(AnswerCarry.isBody(table))
        assertTrue(AnswerCarry.isBody("Found these: \n-A, 299, \n-B, 349"))
        assertTrue(AnswerCarry.isBody("1. Acetate \n2.b"))
    }

    // Multiline, long progress statement is not the text: cannot be answered earlier
    @Test fun multiLineProgressNoteIsNotABody() {
        val note = "The settings have been opened. \n now checks the network name and signal strength listed on the WLAN page, confirms that the user is talking about the same network, and decides whether to switch to another network next or forget the current network reconnection."
        assertTrue(!AnswerCarry.isBody(note))
        assertEquals("The network is connected to the home.", AnswerCarry.merge(note, "The network is connected to the home."))
    }

    @Test fun bodyMissingFromTheAnswerIsPutInFront() {
        assertEquals("Two versions are listed in the table above $table\n\n.", AnswerCarry.merge(table, "Two versions are listed in the table above."))
    }

    @Test fun answerThatAlreadyHasTheBodyIsKept() {
        val full = "Python version: \n$table\n is still in support of the support period."
        assertEquals(full, AnswerCarry.merge(table, full))
        assertEquals("Okay", AnswerCarry.merge("I'll open the download page first", "Okay"))
        assertEquals("Okay", AnswerCarry.merge(null, "Okay"))
    }

    // The entire cycle: the form is written next to the last call, the last one says "as above" and the reply is submitted with the form (as is the case when checking back); the call without the text is not answered once at the midpoint
    @Test fun loopCarriesTheBodyWrittenWithTheLastCall() = runTest {
        fun withText(id: String, text: String) = ModelReply(listOf(Part.Text(text), Part.ToolCall(id, "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val bare = ModelReply(listOf(Part.ToolCall("c2", "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val carried = AgentLoop(FakeModel(withText("c1", table), answerReply("As required, see table above."), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("List the support status of Python versions").let { it as? TaskState.Succeeded ?: error("ended as $it") }
        assertEquals("$table\n\n has been listed as required and see the table above.", carried.answer)

        val stale = AgentLoop(FakeModel(withText("c1", table), bare, answerReply("Okay"), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("List the support status of Python versions").let { it as? TaskState.Succeeded ?: error("stale ended as $it") }
        assertEquals("Okay", stale.answer)
    }
}
