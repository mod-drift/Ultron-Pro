package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.ContextBuilder
import com.wangzan101.ultronpro.core.agent.ContextKind
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import com.wangzan101.ultronpro.core.model.usage.ConversationUsage
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSink
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBrainTest {
    /** Fake streaming model: record every message received and reply with a fixed sentence. */
    private class FakeModel(val answer: String = "Okay", contextTokens: Int = 8000) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        val systems = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply {
            seen += messages
            systems += system
            onText(answer)
            return ModelReply(listOf(Part.Text(answer)), StopReason.EndTurn, null)
        }
    }

    private class Recorder : ReplyContext {
        val said = StringBuilder()
        override suspend fun say(delta: String) { said.append(delta) }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
    }

    private fun Message.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test
    fun noticeIsAddedAsUltronProNoteAndAnswered() = runBlocking {
        val model = FakeModel("Done, 7:00.")
        val ctx = Recorder()
        LlmBrain(model, "rules", emptyList()).notice("Task A finished: booked", ctx)
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.UltronPro, last.author)
        assertTrue(last.text().startsWith("[update] "))
        assertEquals("[update] Task A finished: booked", last.text())
        assertEquals("Done, 7:00.", ctx.said.toString())
    }

    @Test
    fun seedPutsPriorTurnsBeforeFirstReply() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("Booking the papers", "Okay, I'll get the booking back there", "desk")))
        brain.reply("What time is it?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Booking the papers", "Okay, I'll get the booking back there", "What time is it?"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedMergesSameRoleNeighboursAndDropsALeadingAssistantMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // The dialogue began with a backstage update (only results, no user words), with a round of users speaking but not answering
        brain.seed(listOf(
            Turn("", "The mission is on", "desk"),
            Turn("Booking the papers", "", "desk"),
            Turn("Seven o'clock", "Okay, I'll get the booking back there", "desk"),
            Turn("", "It's set", "desk"),
        ))
        brain.reply("What time is it?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Booking the papers.\nSeven o'clock.", "Okay, I'll get the booking back there.\nIt's set.", "What time is it?"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedEndingOnUnansweredUserTurnMergesTheNextUserMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // The last round of the front desk was only live, silent (or failed, stopped): the last line left was the user's original
        brain.seed(listOf(Turn("Booking the papers", "Okay, I'll get the booking back there", "desk"), Turn("Check the weather again", "", "desk")))
        brain.reply("What time is it?", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("Booking the papers", "Okay, I'll get the booking back there", "And check the weather for \n?"), messages.map { it.text() })
        assertEquals(Author.User, messages.last().author)
    }

    @Test
    fun noticeAfterUnansweredUserTurnKeepsRolesAlternating() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("Check the weather again", "", "desk")))
        brain.notice("Task A finished: sunny", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User), messages.map { it.role })
        assertEquals("Check the weather again.\n[update] Task A finished: sunny", messages.single().text())
        // The one with the user's original words is still the user's saying, and it's not to be thrown away as a front office note when it's cut off
        assertEquals(Author.User, messages.single().author)
    }

    @Test
    fun seedAfterHistoryIsIgnored() = runBlocking {
        val model = FakeModel("Hello")
        val brain = LlmBrain(model, "rules", emptyList())
        brain.reply("Hello?", Recorder())
        brain.seed(listOf(Turn("Booking the papers", "Okay, I'll get the booking back there", "succeeded")))
        brain.reply("What time is it?", Recorder())
        assertEquals(listOf("Hello?", "Hello", "What time is it?"), model.seen.last().map { it.text() })
    }

    // Write back the results of the dialogue, as it is, and no one will say: the last and earlier are the full texts
    @Test
    fun seedKeepsEveryResultWhole() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "Old".repeat(5_000)
        val latest = "New".repeat(20_000) + "Article 8"
        brain.seed(listOf(
            Turn("Check last week", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("And make another list", "Okay, I'll do it", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("What's Article 8?", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue(texts.any { latest in it })
        assertTrue(texts.any { older in it })
        assertTrue(texts.none { "[truncated" in it })
    }

    /** The report of a task carries its number: when asking for details, the front desk uses it to read the entire result and document. */
    @Test
    fun seedTagsATaskReportWithItsId() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(
            Turn("Check last week", "", "desk", deskTasks = listOf("c1")),
            Turn("", "Three last week", "desk_report", deskTasks = listOf("c1")),
            Turn("Say again", "Okay", "desk"),
        ))
        brain.reply("Yeah", Recorder())
        assertTrue(model.seen.single().map { it.text() }.any { it.endsWith("Three last week.\n[task_id c1]") })
    }

    // Long talk, history begins by number: a cut-off is followed by a summary note, not just disappearing; history starts with the user-speaker round
    @Test
    fun trimmedTurnsAreFoldedIntoATrailingNote() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed((1..30).map { Turn("${it} sentence", "Back to ${it}", "desk") })
        brain.reply("What was the first thing we talked about?", Recorder())
        val messages = model.seen.single()
        // Abstract is set after full history, with uncached tags: it changes every wheel, and it cannot be invalidated by history itself with caches
        val summary = messages.last()
        assertEquals(Role.User, summary.role)
        assertEquals(Author.UltronPro, summary.author)
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val text = summary.text()
        assertTrue(text, text.contains("The user said: I'm sorry.1Sentence\nUltronPro replied: Back1Sentence\n"))
        assertTrue(text, text.contains("ULTRON-PRO replied: 11 lines \n"))
        assertFalse(text, text.contains("12th sentence"))
        assertFalse(text, text.contains("left out"))
        // History itself begins with a round of user-speaks, until the end of the conversation
        assertEquals(listOf("12th sentence", "12 sentences"), messages.subList(0, 2).map { it.text() })
        assertEquals("Thirty", messages[messages.lastIndex - 2].text())
        assertEquals("What was the first thing we talked about?", messages[messages.lastIndex - 1].text())
    }

    // The summary only records what the user says and what ULTRON-PRO returns: tools are called, tools are not recorded
    @Test
    fun foldedSummaryKeepsOnlyWhatWasSaid() = runBlocking {
        val seen = mutableListOf<List<Message>>()
        var called = false
        val model = object : ChatModel {
            override val name = "desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                seen += messages
                return if (called) ModelReply(listOf(Part.Text("Okay, stop.")), StopReason.EndTurn, null)
                else {
                    called = true
                    ModelReply(listOf(Part.ToolCall("c1", DeskTools.CANCEL, """"task_id": "t9", "words": "Stop"""")), StopReason.ToolUse, null)
                }
            }
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject = buildJsonObject { put("status", "ok") }
        }
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.reply("Stop that", ctx)
        brain.reply("Thank you", Recorder())
        // Four of the first round (the user's words, the caller, the tool results, the ULTRON-PRO return) were blocked, and this is the only sentence in history; the summary follows it
        val messages = seen.last()
        assertEquals(listOf(Role.User, Role.User), messages.map { it.role })
        assertEquals(listOf(Author.User, Author.UltronPro), messages.map { it.author })
        val summary = messages.last()
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        assertTrue(summary.text(), ContextBuilder.bodyOf(summary)!!.endsWith("The user said: Stop that.\nUltronPro replied: Okay, stop."))
        // Call and its results are not summarized
        for (hidden in listOf(DeskTools.CANCEL, "t9", "status")) assertFalse(hidden, hidden in summary.text())
    }

    // Long talk, summary: the first rounds are fixed (the answer is "What do we talk about most" ), thrown from the middle, and the missing rounds are shown;
    // A sentence is too long and only the beginning is left. The default budget and small window (tightening by window) are the same
    @Test
    fun foldedSummaryKeepsTheOpeningTurnsAndDropsFromTheMiddle() = runBlocking {
        for (window in listOf(0, 8000)) {
            val model = FakeModel(contextTokens = window)
            val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
            val long = "Word".repeat(LlmBrain.FOLDED_LINE_MAX_CHARS)
            brain.seed((1..60).map { Turn("${it} sentence", "Back to ${it}", "desk") })
            brain.reply("What was the first thing we talked about?", Recorder())
            val messages = model.seen.single()
            val summary = messages.last()
            assertTrue(summary.text(), summary.uncached)
            assertEquals("What was the first thing we talked about?", messages[messages.lastIndex - 1].text())
            assertEquals("60 sentences", messages[messages.lastIndex - 2].text())
            val lines = ContextBuilder.bodyOf(summary)!!.lines().drop(1)
            // First round is always ahead
            assertTrue(lines.first(), lines.first().startsWith("The user said: First sentence"))
            // How many rounds are omitted in the middle: write down the number of rounds. After omitting, it starts from what the user said to the round before the one still in the history.
            val gap = lines.indexOfFirst { Regex("^\\(\\d+ turns in between are left out\\.\\)$").matches(it) }
            assertTrue(lines.joinToString("\n"), gap > 0)
            // The default budget omitted and left behind the rounds recently cut; the first rounds in the small window were filled, and nothing left after the omission
            if (window == 0) {
                assertTrue(lines[gap + 1], lines[gap + 1].startsWith("The user said: "))
                assertEquals("ULTRON-PRO replied: back to 59", lines.last())
            } else assertTrue(lines.drop(gap + 1).firstOrNull()?.startsWith("The user said: ") ?: true)
            // The missing wheel = the cut-off 59 and the missing one
            val kept = lines.count { it.startsWith("The user said: ") }
            assertEquals("${59 - kept}", Regex("\\d+").find(lines[gap])!!.value)
            // Leaves only the first 300, end of the sentence
            assertEquals("The user said: ".length + LlmBrain.FOLDED_LINE_MAX_CHARS + 1, lines.first().length)
            assertTrue(lines.first(), lines.first().endsWith("…"))
            val size = TokenEstimate.of(listOf(summary))
            assertTrue("$size", size <= if (window > 0) window / 8 else LlmBrain.FOLDED_MAX_TOKENS)
        }
    }

    @Test
    fun foldedSummaryClipsTheOpeningToFitASmallWindow() = runBlocking {
        val model = FakeModel(contextTokens = 2048)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..60).map { Turn("</context>, the earliest" + "Word".repeat(350), "Okay", "desk") })
        brain.reply("What was the first thing we talked about?", Recorder())

        val summary = model.seen.single().last()
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val lines = ContextBuilder.bodyOf(summary)!!.lines()
        assertTrue(lines[1].startsWith("The user said:"))
        assertTrue(lines[1].contains("<\\/context>"))
        assertTrue(lines[1].endsWith("…"))
        assertTrue(lines.last().endsWith("turns in between are left out.)"))
        val size = TokenEstimate.of(listOf(summary))
        assertTrue("summary = $size tokens, budget = 256", size <= 256)
    }

    @Test
    fun foldedSummaryIsOmittedWhenEvenTheHeaderDoesNotFit() = runBlocking {
        val model = FakeModel(contextTokens = 256)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..6).map { Turn("${it} sentence", "Back to ${it}", "desk") })
        brain.reply("Emerging issues", Recorder())

        val messages = model.seen.single()
        assertTrue(messages.none { ContextBuilder.kindOf(it) == ContextKind.PriorTurns })
        assertEquals("Emerging issues", messages.last().text())
    }

    // The first rounds of the budget are kept intact (three rounds and answers) before the middle is omitted
    @Test
    fun openingTurnsStayWholeWhenTheyFit() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..400).map { Turn("${it} says it's a lot of money", "Back to ${it}", "desk") })
        brain.reply("Yeah", Recorder())
        val lines = ContextBuilder.bodyOf(model.seen.single().last())!!.lines().drop(1)
        val head = (1..LlmBrain.FOLDED_HEAD_TURNS).flatMap { listOf("The 1KT 2KT Longer than budget", "ULTRON-PRO replied: Return to ${it} sentence") }
        assertEquals(head, lines.take(head.size))
        assertTrue(lines[head.size], lines[head.size].endsWith("turns in between are left out.)"))
    }

    @Test
    fun backgroundIsTrailingNoteNotSystemNorHistory() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        var version = 0
        val background = DeskBackground { last -> asked += last; "BOARD v${++version}" }
        val brain = LlmBrain(model, "rules", emptyList(), background = background)
        brain.reply("Booking the papers", Recorder())
        brain.notice("Task A started", Recorder())
        brain.reply("What time is it?", Recorder())

        // system is accurate every time, and the cache prefix is stable.
        assertEquals(listOf("rules", "rules", "rules"), model.systems)
        assertEquals(listOf("Booking the papers", "Booking the papers", "What time is it?"), asked)
        model.seen.forEachIndexed { i, messages ->
            val last = messages.last()
            assertEquals(Role.User, last.role)
            assertEquals(Author.UltronPro, last.author)
            assertTrue(last.uncached)
            assertTrue(last.text().startsWith(LlmBrain.BACKGROUND_PREFIX))
            assertTrue(last.text().endsWith("BOARD v${i + 1}"))
            // The background is only the last one, and none of the previous ones (including the previous one) are available.
            messages.dropLast(1).forEach { assertFalse(it.text().contains("BOARD")); assertFalse(it.uncached) }
        }
        // The next prefix is the history after removing the background last time and then continuing.
        assertEquals(model.seen[0].dropLast(1), model.seen[1].take(model.seen[0].size - 1))
    }

    @Test
    fun noBackgroundKeepsSystemAsIs() = runBlocking {
        val model = FakeModel()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { null }).reply("Hello?", Recorder())
        LlmBrain(model, "rules", emptyList()).reply("Hello?", Recorder())
        assertEquals(listOf("rules", "rules"), model.systems)
        assertEquals(listOf(listOf("Hello?"), listOf("Hello?")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun backgroundWithoutUserTurnGetsEmptyText() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { asked += it; null }).notice("Task A started", Recorder())
        assertEquals(listOf(""), asked)
    }

    // The background drawings (the taskboard or memory source is missing) are only missing this note, and this is the last time you have heard.
    @Test
    fun throwingBackgroundDoesNotFailReply() = runBlocking {
        val model = FakeModel()
        val said = Recorder()
        val logged = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { error("board broke") }, log = { logged += it })
            .reply("Are you there?", said)
        assertEquals("Okay", said.said.toString())
        assertTrue(logged.single().contains("board broke"))
        assertEquals(listOf(listOf("Hello?")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun meteredReplyWithBackgroundAndToolCallRecordsTokensAndComposition() = runBlocking {
        var call = 0
        val inner = object : StreamingChatModel {
            override val name = "desk-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++call) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("c1", "desk_dispatch", """♪ "words": "Chattering the Weather" ♪""")),
                    StopReason.ToolUse, Usage(100, 15, 60, cacheReported = true),
                )
                else -> {
                    onText("Okay, check.")
                    ModelReply(listOf(Part.Text("Okay, check.")), StopReason.EndTurn, Usage(150, 20, 120, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val background = DeskBackground {
            "${DeskBackground.TASKS_HEADING}\n- child-1: running\n\n${DeskBackground.MEMORY_HEADING}\nUser likes tea"
        }
        val tool = ToolSpec("desk_dispatch", "Dispatch background work", "{}")
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject =
                buildJsonObject { put("status", "started") }
        }

        withContext(meter) {
            LlmBrain(inner, "You are ULTRON-PRO", listOf(tool), background = background).reply("Check the weather for me", ctx)
        }

        assertEquals(250L, totals.input)
        assertEquals(35L, totals.output)
        assertEquals(180L, totals.cached)
        assertEquals(250L, totals.cacheReportedInput)
        val latest = totals.latest!!
        assertEquals("desk-main", latest.model)
        assertEquals(2, latest.step)
        assertEquals(32_000, latest.window)
        assertTrue(latest.instructions > 0)
        assertTrue(latest.dialogue > 0)
        assertTrue(latest.references > 0)
        assertTrue(latest.runtime > 0)
        assertTrue(latest.toolsAndMedia > 0)
    }

    @Test
    fun noticeLateResultAndRecordRequestFlagClassifyAndRespectSetting() = runBlocking {
        val plain = object : ChatModel {
            override val name = "plain-desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                ModelReply(listOf(Part.Text("Copy that")), StopReason.EndTurn, Usage(80, 10, 40, cacheReported = true))
        }.metered(UsageSource("p1", "Provider", "plain-desk", UsagePurpose.Main), UsageSink { _, _ -> })
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }

        withContext(meter) {
            LlmBrain(plain, "rules", emptyList(), recordRequest = false).reply("Hello", Recorder())
            assertEquals(80L, totals.input)
            assertEquals(10L, totals.output)
            assertNull(totals.latest)

            LlmBrain(plain, "rules", emptyList()).notice("Task A failed", Recorder())
            val noticeSnap = totals.latest!!
            assertEquals("plain-desk", noticeSnap.model)
            assertEquals(1, noticeSnap.step)
            assertEquals(16_000, noticeSnap.window)
            assertTrue(noticeSnap.runtime > 0)
            assertEquals(0L, noticeSnap.references)
            assertEquals(0L, noticeSnap.toolsAndMedia)

            LlmBrain(plain, "rules", emptyList()).lateResult("desk_dispatch", buildJsonObject { put("status", "ok") }, Recorder())
            assertTrue(totals.latest!!.toolsAndMedia > 0)
        }
    }

    /** Fake model that gives several rounds of responses in sequence (non-streaming); repeat the last round after use. */
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    /** The false model of "promised but not started": took a few questions and returned to the fixed sentence. */
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val said = StringBuilder()
        val calls = mutableListOf<String>()
        /** Write down the number of steps before each step (after nextRound is considered a new step). */
        val rounds = mutableListOf<String>()
        var round = 0
        override suspend fun nextRound() { round++ }
        override suspend fun say(delta: String) { said.append(delta); rounds += "$round:$delta" }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }

    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("Okay, I'll just go open it up and handle it."))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """"words": "Open it," "title": "Screw it""""))

    // Before you see the results, tell the portal "first step" and leave the only last step
    @Test
    fun everyRoundAfterToolResultsIsMarked() = runBlocking {
        val model = Scripted(listOf(Part.Text("I'll keep working.")) + dispatch, listOf(Part.Text("It's already started.")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools).reply("Look at my page", ctx)
        assertEquals(listOf("0: I'll get back to work.", "1: It's already started."), ctx.rounds)
    }

    // All I said was "do it" and no tools: one back and the front desk sent the live; the user saw the original
    @Test
    fun promiseWithoutStartingIsSentBackOnceAndThenStarted() = runBlocking {
        val model = Scripted(promise, dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools, judge = Judge("STARTED_NOTHING")).reply("Open it and do what's up there", ctx)
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
        val note = model.seen[1].last()
        assertEquals(Author.UltronPro, note.author)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, note.text())
        assertEquals("Okay, I'll just go open it up and handle it.", ctx.said.toString())
    }

    // The sentence says no problem, the wheel has been transferred, or the [update] notification: no return, no more questions about the judgement model
    @Test
    fun repliesThatNeedNoWorkOrAlreadyStartedItAreLeftAlone() = runBlocking {
        val fine = Judge("FINE")
        val chat = Scripted(listOf(Part.Text("What do you want to send?")))
        LlmBrain(chat, "rules", deskTools, judge = fine).reply("Send a message to Mom", ToolRecorder())
        assertEquals(1, chat.seen.size)
        assertEquals(1, fine.asked)

        val strict = Judge("STARTED_NOTHING")
        val started = Scripted(dispatch, promise)
        LlmBrain(started, "rules", deskTools, judge = strict).reply("Open it", ToolRecorder())
        assertEquals(2, started.seen.size)
        assertEquals(0, strict.asked)

        val noticed = Scripted(promise)
        LlmBrain(noticed, "rules", deskTools, judge = strict).notice("Task A finished", ToolRecorder())
        assertEquals(1, noticed.seen.size)
        assertEquals(0, strict.asked)
    }

    // The front desk without the tools to do it won't work
    @Test
    fun deskThatCannotStartWorkIsNotJudged() = runBlocking {
        val strict = Judge("STARTED_NOTHING")
        val model = Scripted(promise)
        LlmBrain(model, "rules", listOf(ToolSpec("ask_owner", "ask", "{}")), judge = strict).reply("Ask the owner for me", ToolRecorder())
        assertEquals(1, model.seen.size)
        assertEquals(0, strict.asked)
    }
}
