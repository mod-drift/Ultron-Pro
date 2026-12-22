package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationTitlerTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Model for replying to fixed text; an error is thrown when [fail] is used, and never returns when [hang] is used. */
    private class Titler(private val reply: String = "", private val fail: Boolean = false, private val hang: Boolean = false) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        val requests = mutableListOf<List<Message>>()
        var system: String? = null
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            this.system = system
            requests += messages
            if (fail) error("offline")
            if (hang) delay(60_000)
            return ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
        }
    }

    private fun store() = ConversationStore(tmp.newFolder("c"))
    private fun text(m: Titler) = m.requests.single().flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test fun titlesTheFirstMessageOnce() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("Near the river")
        ConversationTitler.ensure(s, id, "Show me the highest score of the river's food around here", models = { listOf(m) })
        assertEquals("Near the river", s.title(id))
        // And then again, no more requests
        val again = Titler("- What other name?")
        ConversationTitler.ensure(s, id, "Second sentence", models = { listOf(again) })
        assertEquals("Near the river", s.title(id))
        assertTrue(again.requests.isEmpty())
    }

    @Test fun promptCarriesOnlyTheFirstMessage() = runBlocking {
        val m = Titler("- I'll get you a high-speed ticket")
        ConversationTitler.generate(listOf(m), "We'll book the high-level tickets for tomorrow")
        assertEquals("<message>\nWe'll book the high-level tickets for tomorrow.\n</message>", text(m))
    }

    /** The first sentence asked on the browser page: The page description is not given to the model that creates the title, only what the user says. */
    @Test fun pageContextIsNotPartOfTheTitleInput() = runBlocking {
        val m = Titler("Headphones")
        val first = com.wangzan101.ultronpro.core.agent.AttachedPage.compose(
            com.wangzan101.ultronpro.core.agent.AttachedPage.Page("https://shop.example.com/s", "Search Results"), "Pick the best one to judge")
        assertEquals("Headphones", ConversationTitler.generate(listOf(m), first))
        assertTrue(text(m).contains("Pick the best one to judge"))
        assertFalse(text(m).contains("shop.example.com"))
    }

    @Test fun notRegeneratedOnceTheConversationHasTurns() = runBlocking {
        val s = store()
        val id = s.newConversation()
        s.append(id, Turn("Check the weather", "Clear", "succeeded"))
        val m = Titler("Weather")
        ConversationTitler.ensure(s, id, "Check the weather", models = { listOf(m) })
        assertNull(s.title(id))
        assertTrue(m.requests.isEmpty())
        // The old conversation has no title. It's still the first sentence in the list
        assertEquals("Check the weather", s.list().single().title)
    }

    @Test fun failureLeavesNoTitle() = runBlocking {
        val s = store()
        val id = s.newConversation()
        ConversationTitler.ensure(s, id, "Check the weather", models = { listOf(Titler(fail = true)) })
        assertNull(s.title(id))
        s.append(id, Turn("Check the weather", "Clear", "succeeded"))
        assertEquals("Check the weather", s.list().single().title)
    }

    @Test fun fallsBackToTheNextModelAndTimesOut() = runBlocking {
        assertEquals("Weather", ConversationTitler.generate(listOf(Titler(fail = true), Titler("Weather")), "Check the weather"))
        assertNull(ConversationTitler.generate(listOf(Titler(hang = true)), "Check the weather", timeoutMs = 50))
        assertNull(ConversationTitler.generate(emptyList(), "Check the weather"))
    }

    @Test fun screenOnlyMessageIsNotTitled() = runBlocking {
        val m = Titler("Screen")
        val line = com.wangzan101.ultronpro.core.screen.user.UserScreenMessage.line("abc")
        assertNull(ConversationTitler.generate(listOf(m), line))
        assertTrue(m.requests.isEmpty())
        // Only the text is given to the model
        ConversationTitler.generate(listOf(m), line + "What's this?")
        assertEquals("<message>\nWhat is this?\n</message>", text(m))
    }

    @Test fun cleansTheReply() {
        assertEquals("Near the river", ConversationTitler.clean("\"At the edge of the river.\""))
        assertEquals("Near the river", ConversationTitler.clean("Title: Near-clan canyon."))
        assertEquals("Book train", ConversationTitler.clean("\"Book train\"\nOverburdened explanation"))
        // The response is not a title (in reply, explanation or rejection): no, no, no
        assertNull(ConversationTitler.clean("One".repeat(40)))
        assertNull(ConversationTitler.clean("I'm sorry, I can't just turn on your device, but I can tell you how to look at it"))
        assertEquals("One".repeat(16), ConversationTitler.clean("One".repeat(16)))
        assertNull(ConversationTitler.clean("  \n "))
        assertNull(ConversationTitler.clean("「」"))
    }

    @Test fun titleCarriesLanguageDirective() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("Open WhatsApp")
        ConversationTitler.ensure(s, id, "open whatsapp say hello to Ved", models = { listOf(m) }, language = "en")
        val capturedSystemPrompt = m.system!!
        assertTrue(capturedSystemPrompt.contains("Communication & Reasoning Language"))
        assertTrue(capturedSystemPrompt.contains("final replies in English"))
        assertEquals("Open WhatsApp", s.title(id))
    }

    @Test fun nullAndSystemMirrorUserPromptWithoutFabricatedTag() = runBlocking {
        for (language in listOf(null, "", "system")) {
            val m = Titler("Open WhatsApp")
            ConversationTitler.generate(listOf(m), "open whatsapp say hello to Ved", language = language)
            val capturedSystemPrompt = m.system!!
            assertTrue(capturedSystemPrompt.contains("Always mirror the language of the user's prompt"))
            assertFalse(capturedSystemPrompt.contains("final replies in English."))
            assertFalse(capturedSystemPrompt.contains("# Language set"))
        }
    }

    @Test fun cjkAndAlphabeticTitlesUseDifferentLimits() = runBlocking {
        assertEquals("Boundaries".repeat(16), ConversationTitler.generate(listOf(Titler("Boundaries".repeat(16))), "name this", language = "en"))
        assertNull(ConversationTitler.generate(listOf(Titler("Boundaries".repeat(17))), "name this", language = "en"))
        assertEquals("a".repeat(40), ConversationTitler.generate(listOf(Titler("a".repeat(40))), "name this", language = "en"))
        assertNull(ConversationTitler.generate(listOf(Titler("a".repeat(41))), "name this", language = "en"))
    }

    @Test fun mixedScriptTitleUsesDeterministicLimit() = runBlocking {
        for (cjk in listOf("Boundaries", "Yeah?", "\uD840\uDC00")) {
            // With Chinese and Japanese, press 16: Overtaken
            assertNull(cjk, ConversationTitler.generate(listOf(Titler("a".repeat(20) + cjk)), "name this", language = "en"))
            assertEquals(cjk, "a".repeat(10) + cjk, ConversationTitler.generate(listOf(Titler("a".repeat(10) + cjk)), "name this", language = "en"))
        }
    }

    /** When the lightweight model answers this sentence (not like the title), start with the next model; if it doesn’t look like the answer, don’t remember it, and use the first sentence for the interface. */
    @Test fun aReplyInsteadOfATitleFallsToTheNextModel() = runBlocking {
        val answering = Titler("Sorry, I can't just open your device settings, but you can check the batteries in the settings")
        assertEquals("View battery status", ConversationTitler.generate(listOf(answering, Titler("View battery status")), "Open settings to see batteries"))
        assertNull(ConversationTitler.generate(listOf(answering), "Open settings to see batteries"))
    }

    /** The old version of the manual title also has no source tag, and it must still be retained when the length is exactly equal to the upper limit of the model. */
    @Test fun legacyAndRenamedTitlesAtTheLimitSurviveReopening() {
        val dir = tmp.newFolder("titles")
        val s = ConversationStore(dir)
        val legacy = s.newConversation()
        val renamed = s.newConversation()
        java.io.File(dir, "$legacy.title").writeText("Item".repeat(8))
        assertTrue(s.setTitle(renamed, "Model Title"))
        assertTrue(s.titleByModel(renamed))
        assertTrue(s.rename(renamed, "a".repeat(40)))

        val reopened = ConversationStore(dir)
        assertEquals("Item".repeat(8), reopened.title(legacy))
        assertEquals("a".repeat(40), reopened.title(renamed))
        assertFalse(reopened.titleByModel(renamed))
        assertFalse(reopened.setTitle(legacy, "New Title"))
    }

    @Test fun titleRoundTripsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        assertFalse(a.setTitle(id, "  "))
        assertTrue(a.setTitle(id, "Near the river"))
        assertFalse(a.setTitle(id, "Change it"))
        a.append(id, Turn("Show me the highest score of the river's food around here", "Okay", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals("Near the river", b.title(id))
        assertEquals("Near the river", b.list().single().title)
        // The title is not in the dialogue file. It's read in the same way
        assertEquals(listOf("Show me the highest score of the river's food around here"), b.turns(id).map { it.userText })
        assertNull(b.title("Cannot initialise Evolution's mail component"))
    }
}
