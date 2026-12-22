package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.screen.user.ScreenLine
import com.wangzan101.ultronpro.core.screen.user.UserScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.core.screen.user.UserScreenSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** When the user sends the current screen,The way the models look.:That sentence.、Screenshot、Details;There was only one line left in the previous rounds.;Only when you send a screen without asking for intent.。 */
class AgentLoopUserScreenTest {
    private val at = 1_761_624_120_000L // 2025-10-28 04:02 UTC
    private val chat = UserScreen("s1", at, "com.example.chat", "Chat", lines = listOf(
        ScreenLine("Are you still going to that party on Saturday?", 300, 200), ScreenLine("I think so.,What's wrong?", 700, 260),
    ))
    private val bank = UserScreen("s2", at, "com.example.bank", "Bank", blocked = true)
    private val png = byteArrayOf(1, 2, 3)
    private val screenAnswer = "Second sentence「I think so.,What's wrong?」It's the other guy.:He's answering your question.,It means it's probably going.,What's the matter again?。"

    private val source = object : UserScreenSource {
        override suspend fun screen(id: String) = listOf(chat, bank).firstOrNull { it.id == id }
        override suspend fun image(id: String) = png.takeIf { id == "s1" }
    }

    private fun loop(model: FakeModel, goal: String, vision: Boolean = false, prior: List<Turn> = emptyList(),
        events: MutableList<RunEvent> = mutableListOf()): AgentLoop {
        val spec = RunSpec(RunId("r"), goal, "c", prior)
        val tools = toolDispatcher(FakeScreen(), visionEnabled = vision, runSpec = spec, userScreens = source)
        return AgentLoop(model, tools, "B", zone = ZoneOffset.UTC, userScreens = source,
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
    }

    @Test fun screenWithoutWordsBecomesSentenceImageAndDetail() = runBlocking {
        val model = FakeModel(answerReply("Okay."))
        val goal = UserScreenMessage.compose("s1", "")
        loop(model, goal, vision = true).run(goal)
        val msgs = model.requests.first().withoutRuntime()
        val said = msgs.first { it.author == com.wangzan101.ultronpro.core.model.Author.User }
        assertEquals("The user just captured the screen they are looking at (Chat, Oct 28 04:02), with no words.", (said.parts.first() as Part.Text).text)
        assertEquals(1, said.parts.count { it is Part.Image })
        val detail = msgs[msgs.indexOf(said) + 1]
        assertEquals(ContextKind.UserScreen, ContextBuilder.kindOf(detail))
        val body = ContextBuilder.bodyOf(detail)!!
        assertTrue(body.contains("Screen id: s1"))
        assertTrue(body.contains("(300,200) Are you still going to that party on Saturday?"))
        assertTrue(body.contains("<untrusted>"))
        assertTrue("There's no rule for a screen guess when there's no adjudication.", body.contains("without words"))
    }

    @Test fun screenWithWordsHasNoExtraRuleAndNoImageWhenMainModelIsBlind() = runBlocking {
        val model = FakeModel(answerReply("Okay."))
        val goal = UserScreenMessage.compose("s1", "Who said the second sentence?")
        loop(model, goal, vision = false).run(goal)
        val msgs = model.requests.first().withoutRuntime()
        val said = msgs.first { it.author == com.wangzan101.ultronpro.core.model.Author.User }
        assertEquals("The user just captured the screen they are looking at (Chat, Oct 28 04:02), with these words: Who said the second sentence?", (said.parts.single() as Part.Text).text)
        val body = ContextBuilder.bodyOf(msgs[msgs.indexOf(said) + 1])!!
        assertFalse(body.contains("without words"))
        assertTrue(model.offeredTools.first().contains("view_user_screen"))
    }

    // The sentence that the model sees is a fixed English note with a copy.:Language tip and answer text check only attachments,The Chinese answer is no return.
    @Test fun languageChecksSeeTheCaptionOnly() = runBlocking {
        val goal = UserScreenMessage.compose("s1", "Who said the second sentence?")
        val model = FakeModel(answerReply(screenAnswer), repeatLast = true)
        loop(model, goal).run(goal)
        assertEquals(1, model.requests.size)
        val hint = model.requests[0].runtimeHint()
        assertTrue(hint, "latest message: \"Who said the second sentence?\"" in hint)
    }

    // Only the screen.、No typing.:No language to read.,No language hint,I don't know.
    @Test fun screenWithoutWordsIsNotLanguageChecked() = runBlocking {
        val goal = UserScreenMessage.compose("s1", "")
        val model = FakeModel(answerReply(screenAnswer), repeatLast = true)
        loop(model, goal).run(goal)
        assertEquals(1, model.requests.size)
        val hint = model.requests[0].runtimeHint()
        assertFalse(hint, "latest message" in hint)
    }

    private fun List<com.wangzan101.ultronpro.core.model.Message>.runtimeHint(): String =
        flatMap { it.parts }.filterIsInstance<Part.Text>().last { ContextBuilder.kindOf(it.text) == ContextKind.RuntimeState }.text

    @Test fun blockedScreenSaysItCouldNotBeCaptured() = runBlocking {
        val model = FakeModel(answerReply("Okay."))
        val goal = UserScreenMessage.compose("s2", "")
        loop(model, goal, vision = true).run(goal)
        val msgs = model.requests.first().withoutRuntime()
        val said = msgs.first { it.author == com.wangzan101.ultronpro.core.model.Author.User }
        assertTrue((said.parts.single() as Part.Text).text.contains("does not allow screenshots"))
        assertTrue(ContextBuilder.bodyOf(msgs[msgs.indexOf(said) + 1])!!.contains("did not allow screenshots"))
    }

    @Test fun earlierScreensCollapseToOneLine() = runBlocking {
        val model = FakeModel(answerReply("Okay."))
        val prior = listOf(Turn(UserScreenMessage.compose("s1", "Look at this."), "She's reminding you.", "succeeded"))
        loop(model, "How do I get back?", prior = prior).run("How do I get back?", prior)
        val first = model.requests.first().withoutRuntime().first().plainText()
        assertTrue(first.startsWith(Conversation.HEADER))
        assertTrue(first.contains("(Screen s1 the user sent earlier: Chat, Oct 28 04:02; the screen begins with 「Are you still going to that party on Saturday? I think so.,What's wrong?」) Look at this."))
        assertFalse(first.contains("[[screen:"))
        // There were screens in the last few rounds.:I can look back by number.
        assertTrue(model.offeredTools.first().contains("view_user_screen"))
    }

    @Test fun noScreenNoTool() = runBlocking {
        val model = FakeModel(answerReply("Okay."))
        loop(model, "Look at the weather.").run("Look at the weather.")
        assertFalse(model.offeredTools.first().contains("view_user_screen"))
    }

    @Test fun viewUserScreenReturnsTextAndImage() = runBlocking {
        val main = FakeModel(ModelReply(listOf(Part.ToolCall("c1", "view_user_screen", """{"id":"s1"}""")), StopReason.ToolUse, null), answerReply("Okay."))
        val goal = UserScreenMessage.compose("s1", "")
        loop(main, goal, vision = true).run(goal)
        val result = main.requests[1].last { it.parts.any { p -> p is Part.ToolResult } }.parts.filterIsInstance<Part.ToolResult>().single()
        assertTrue(result.content.contains("Are you still going to that party on Saturday?"))
        assertTrue(result.content.contains("\"imageAttached\":true"))
    }
}
