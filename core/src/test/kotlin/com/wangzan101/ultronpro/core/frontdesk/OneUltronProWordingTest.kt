package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.model.Part
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only ULTRON-PRO is visible to the user: words that the model can read (prompt words for replies, calls, phone calls, background markers for each round, tool instructions, previous rounds of the task)
 * The only exception is the one that says "don't say that" in the invert.
 */
class OneUltronProWordingTest {
    private val inside = listOf("front desk", "frontdesk", "backend", "back end", "background task", "Front desk", "Backstage")

    private fun assertNoInsideWords(where: String, text: String) {
        val lower = text.lowercase()
        for (word in inside) assertFalse("There's a \"$word\" in $where", word in lower)
    }

    /** The article "Don't mention the inside" (it has to name them), the rest of it is checked. */
    private fun withoutTheDontSayRule(prompt: String): String {
        val start = prompt.indexOf("- Never mention how it works inside")
        assertTrue("The one with the \"don't mention the inside\" clause", start >= 0)
        val end = prompt.indexOf("\n- ", start + 1).takeIf { it > 0 } ?: prompt.length
        return prompt.removeRange(start, end)
    }

    @Test fun replyPromptsSpeakAsOneUltronPro() {
        for (spoken in listOf(false, true)) {
            val prompt = DeskPrompt.user(spoken)
            assertTrue(prompt.startsWith(if (spoken) LlmBrain.SPOKEN_STYLE else "You are ULTRON-PRO"))
            assertNoInsideWords("Reply alert (spoken=$spoken)", withoutTheDontSayRule(prompt))
        }
    }

    @Test fun phonePromptSpeaksAsUltronPro() {
        assertNoInsideWords("Phone tip", DeskPrompt.phone("goal: x", "policy"))
    }

    @Test fun markersAndToolDescriptionsCarryNoInsideWords() {
        assertNoInsideWords("Background Tags", LlmBrain.BACKGROUND_PREFIX)
        for (set in DeskToolSet.entries) assertNoInsideWords("Tool Description $set", DeskTools.specs(set).joinToString("\n"))
    }

    @Test fun earlierTurnsShowOnlyUltronPro() {
        val turns = listOf(
            Turn("I need to book tomorrow's ration", "Okay, I'll get it.", DeskTurn.STATUS, deskTasks = listOf("c1")),
            Turn("And check the exchange rate", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "The dailies are ready", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
        )
        val text = (Conversation.context(turns)!!.parts.single() as Part.Text).text
        assertNoInsideWords("The previous rounds", text)
    }

    /** Summary of chat page history with the beginning truncated (see `LlmBrain`): also only says ULTRON-PRO. */
    @Test fun foldedEarlierTurnsShowOnlyUltronPro() {
        assertNoInsideWords("The first rounds of history were cut off", LlmBrain.FOLDED_HEADER)
    }
}
