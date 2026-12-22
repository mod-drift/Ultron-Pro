package com.wangzan101.ultronpro.calls.briefing

import com.wangzan101.ultronpro.calls.CallTaskBrief
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import org.junit.Assert.*
import org.junit.Test

class VoiceBriefingConversationTest {
    private fun final(text: String) = VolcRealtimeEvent.UserTranscript(text, true)

    @Test fun `only exact standalone owner finalized authorization is accepted`() {
        listOf("I'm done. You go ahead", "I'm done. You go and fight.", " I'm done. You go! ", "I'm done. You go ahead and fight").forEach {
            assertTrue(it, VoiceBriefingAuthorization.matches(final(it)))
        }
        listOf("Don't finish. You go ahead and fight", "When I'm done, you fight", "I'm not finished. You go ahead and fight", "He said I'm done. You go ahead and fight",
            "\"I'm done. You go and fight.\"", "\"I'm done. You go and fight.\"", "I'm done. You're going to fight?", "I'm done. You going to fight?",
            "I'm done. You go ahead and fight, but don't fight", "Like when I'm done. You go", "I'm done. You're going to play \n. Not now", "Go ahead",
        ).forEach { assertFalse(it, VoiceBriefingAuthorization.matches(final(it))) }
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done. You go ahead").copy(isFinal = false)))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done. You go ahead").copy(isCompleteFinal = false)))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done. You go ahead").copy(isCurrentTurn = false)))
    }

    @Test fun `complete owner instructions including corrections are preserved verbatim once`() {
        val conversation = VoiceBriefingConversation(null)
        assertNull(conversation.accept(final("Ask what time tomorrow to open the door. No appointments")))
        assertNull(conversation.accept(final("Change to the day after tomorrow, with a budget of no more than 200")))
        val brief = conversation.accept(final("I'm done. You go ahead"))!!
        assertEquals("Ask what time tomorrow you open the door, don't make an appointment with \n, and the budget is not over 200", brief.context)
        assertEquals(brief, brief.validatedSnapshot())
        assertNull(conversation.accept(final("I'm done. You go ahead")))
    }

    @Test fun `late final fails rather than reordering an owner correction`() {
        val conversation = VoiceBriefingConversation(null)
        try {
            conversation.accept(final("I'm done. You go ahead").copy(isCurrentTurn = false))
            fail("must reject unknown turn ordering")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `authorization cannot omit an unfinished earlier owner instruction`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("Ask for price"))
        // Ordinary completed content is retained while a different item is unfinished.
        assertNull(conversation.accept(final("And ask if it's taxed").copy(hasUnresolvedPriorTurn = true)))
        assertEquals("And ask if it's taxed", conversation.ownerTranscript)
        try {
            conversation.accept(final("I'm done. You go ahead").copy(hasUnresolvedPriorTurn = true))
            fail("must not authorize with an unresolved earlier restriction")
        } catch (failure: VoiceBriefingFailure) {
            assertEquals("The previous submission has not been fully identified and dialed; please re-establish the full account", failure.safeMessage.model)
        }
    }

    @Test fun `duplicate consecutive instruction finals do not duplicate immutable task`() {
        val conversation = VoiceBriefingConversation(null)
        conversation.accept(final("Ask for business hours"))
        conversation.accept(final("Ask for business hours"))
        assertEquals("Ask for business hours", conversation.accept(final("I'm done. You go ahead"))!!.context)
    }

    @Test fun `canceled conversation never returns snapshot`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("Ask for business hours"))
        conversation.cancel()
        assertNull(conversation.accept(final("I'm done. You go ahead")))
    }

    @Test fun `initial brief and spoken constraints all survive handoff`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("Ask for price", listOf("With taxes?"), "Two", "No down payment"))
        conversation.accept(final("I'm asking if I can get a ticket"))
        val context = conversation.accept(final("I'm done. You go ahead"))!!.context
        listOf("Ask for price", "With taxes?", "Two", "No down payment", "I'm asking if I can get a ticket").forEach { assertTrue(context.contains(it)) }
    }

    @Test fun `long instructions fail rather than silently truncate`() {
        val conversation = VoiceBriefingConversation(null)
        try {
            conversation.accept(final("Long".repeat(CallTaskBrief.MAX_CONTEXT_CHARS + 1)))
            fail("must reject overflow")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `incomplete final fails closed even if it is not the authorization phrase`() {
        try {
            VoiceBriefingConversation(null).accept(final("Ask for the price").copy(isCompleteFinal = false))
            fail("must not save partial instructions as a complete task")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `authorizes on English completion phrase and provides English briefing prompt`() {
        listOf("I'm done, make the call", "i am done, make the call.", "Done, make the call!", "I'm done. Make the call.").forEach {
            assertTrue(it, VoiceBriefingAuthorization.matches(final(it)))
        }
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done, make the call").copy(isFinal = false)))
        assertTrue(VoiceBriefingConversation.promptFor("en").contains("Speak concisely in English"))
        assertTrue(VoiceBriefingConversation.promptFor("ja", "Use the tatter.").endsWith("Start 1KT saying: appliance."))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm not done. Make the call.")))
        val brief = CallTaskBrief(goal = "Book a table", questions = listOf("Any window seat?"))
        assertTrue(VoiceBriefingConversation.briefContext(brief, "en").startsWith("\nThe owner has already filled in"))
        assertTrue(VoiceBriefingConversation.briefContext(brief, "zh-Hans").startsWith("\n is the answer that the owner has already filled in"))
        assertEquals(VoiceBriefingConversation.PROMPT, VoiceBriefingConversation.promptFor("zh-CN"))
    }
}
