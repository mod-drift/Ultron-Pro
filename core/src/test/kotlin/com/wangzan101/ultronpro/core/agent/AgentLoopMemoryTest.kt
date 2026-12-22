package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.learn.memory.finishReply
import com.wangzan101.ultronpro.core.learn.memory.memStore
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.proactive.ObservedContext
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunInput
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.TOOLS
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

class AgentLoopMemoryTest {
    private val manual = MemorySource("manual", atMs = 1)
    private fun Message.text() = plainText()

    private fun store() = memStore().apply {
        add(MemoryKind.preference, "The user order no cilantro", listOf("Out of the way"), manual).getOrThrow()
        add(MemoryKind.fact, "The user's company is in Zhang Jiang", listOf("Company"), manual).getOrThrow()
    }

    @Test fun blockInsertedBeforeTaskAfterContext() {
        val s = store()
        val model = FakeModel(finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Order me a takeaway", listOf(Turn("Check the weather", "Sunny", "succeeded")))
        }
        val msgs = model.requests.first().withoutRuntime().map { it.text() }
        assertTrue(msgs[0].startsWith(Conversation.HEADER))
        assertTrue(msgs[1].startsWith("Memories about the user"))
        // The memory is filled with full injection: the company in Zhang Gang, which has nothing to do with the face of the mission, is also here
        assertTrue(msgs[1].contains("The user order no cilantro"))
        assertTrue(msgs[1].contains("Zhang Jiang"))
        assertEquals("Get me a takeout", msgs[2])
    }

    @Test fun unrelatedMemoryStillInjectedInFullMode() {
        val s = store()
        val model = FakeModel(finishReply)
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
        runBlocking { loop.run("Look at the weather tomorrow") }
        val msgs = model.requests.first().withoutRuntime().map { it.text() }
        assertTrue(msgs[0].startsWith("Memories about the user"))
        assertEquals("Look at the weather tomorrow", msgs[1])
        assertEquals(s.items.value.map { it.id }, loop.usedMemoryIds)
        assertTrue(s.items.value.all { it.useCount == 1 })
    }

    @Test fun usedIdsRecordedAndMarked() {
        val s = store()
        val events = mutableListOf<RunEvent>()
        val loop = AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = s)
        runBlocking { loop.run("Get me a takeout") }
        val ids = s.items.value.map { it.id }
        assertEquals(ids, loop.usedMemoryIds)
        assertTrue(s.items.value.all { it.useCount == 1 })
        assertEquals(listOf(ids), events.filterIsInstance<RunEvent.MemoryUsed>().map { it.ids })
    }

    // The user remembers one thing: to do as usual, to save it
    @Test fun savingAMemoryIsNotStrippedAsDiscussion() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user wants a short answer","quote":"A short answer"}""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run("Summarize it yourself: keep your answers brief in the future and write them into your memory")
        }
        assertTrue("It's saved", "User wants to answer briefly" in s.items.value.map { it.content })
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "\"ok\":true" in result)
    }

    // The change is to take the end_not_done and finish: remind them first that the end_not_done was not working, and then answer in words; not just small applications, but they explain how the change was called
    @Test fun endNotDoneRightAfterAChangeIsQuestionedOnce() {
        val s = store()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user wants a short answer","quote":"A short answer"}""")), StopReason.ToolUse, null)
        val end1 = ModelReply(listOf(Part.ToolCall("c2", "end_not_done", """"message": "Recorded, Mission accomplished"""")), StopReason.ToolUse, null)
        val model = FakeModel(save, end1, com.wangzan101.ultronpro.core.testing.answerReply("I got it"))
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s).run("And then you answer a little bit shorter, remember")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        val notice = com.wangzan101.ultronpro.core.prompt.Feedback["loop.end_not_done_after_change"]
        assertTrue(model.requests[2].flatMap { it.parts }.filterIsInstance<Part.Text>().any { notice in it.text })
    }

    // The point on the screen just goes down, doesn't mean it's done: then end_not_done ends up on the spot
    @Test fun endNotDoneAfterAScreenTapEndsAtOnce() {
        val tap = ModelReply(listOf(Part.ToolCall("c1", "phone_tap", """{"x":500,"y":500}""")), StopReason.ToolUse, null)
        val end1 = ModelReply(listOf(Part.ToolCall("c2", "end_not_done", """♪ "message": "No such settings" ♪""")), StopReason.ToolUse, null)
        val model = FakeModel(tap, end1)
        val end = runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B").run("Open that settings") }
        val tapped = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(tapped, "\"ok\":true" in tapped)
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Failed)
        assertEquals(2, model.requests.size)
    }

    // Change, delete memory: find that one first and delete it from the user's turn
    @Test fun editingAMemoryIsNotStrippedAsDiscussion() {
        val s = store()
        val target = s.items.value.first { "Quisine" in it.content }
        val search = ModelReply(listOf(Part.ToolCall("c1", "memory_search", """"query": "Examend"""")), StopReason.ToolUse, null)
        val edit = ModelReply(listOf(Part.ToolCall("c2", "memory_edit",
            """{"op":"delete","id":"${target.id}","quote":"Delete the takeaway memory"}""")), StopReason.ToolUse, null)
        val model = FakeModel(search, edit, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Delete the memory of takeaway")
        }
        val found = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        val result = model.requests[2].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue("$found -> $result", "\"ok\":true" in result)
        assertTrue(s.items.value.none { it.id == target.id && it.status == com.wangzan101.ultronpro.core.learn.memory.MemoryStatus.active })
    }

    // I'm just asking, "What would you do if you deleted it?": if the model was deleted, the tool was not executed, and the memory was still there
    @Test fun aDeleteProposedDuringADiscussionIsNotCarriedOut() {
        val s = store()
        val target = s.items.value.first { "Quisine" in it.content }
        val search = ModelReply(listOf(Part.ToolCall("c1", "memory_search", """"query": "Examend"""")), StopReason.ToolUse, null)
        val edit = ModelReply(listOf(Part.ToolCall("c2", "memory_edit",
            """{"op":"delete","id":"${target.id}","quote":"Delete the takeaway memory"}""")), StopReason.ToolUse, null)
        val model = FakeModel(search, edit, finishReply, finishReply)
        val events = mutableListOf<RunEvent>()
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
                .run("What would you do if I said delete the memory of the takeout? Explain, do not execute.")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        assertTrue(events.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "memory_edit" }.resultJson.contains("edit_not_requested"))
        assertTrue("That one's still there", s.items.value.any { it.id == target.id && it.status == com.wangzan101.ultronpro.core.learn.memory.MemoryStatus.active })
    }

    // Several of them are kept in one note, several of them are not duly collected: the whole mission is not stopped by "continuous failure". The memory is stored, the model is then answered correctly
    @Test fun severalRefusedSavesDoNotStopTheRunAsFailed() {
        val s = store()
        val before = s.items.value.size
        fun save(id: String, content: String, quote: String) = ModelReply(listOf(Part.ToolCall(id, "memory_save",
            """{"kind":"preference","content":"$content","quote":"$quote"}""")), StopReason.ToolUse, null)
        val model = FakeModel(
            save("c1", "User wants to answer briefly", "Just a little bit short"),
            save("c2", "Writing scripts for the user 's usual Python", "Just a little bit short"),
            save("c3", "User lives at 100 Zhang Gang Road", "Just a little bit short"),
            save("c4", "User wakes up every day with 7", "Just a little bit short"),
            save("c5", "People like tea", "It says on the screen that you like tea"),
            finishReply,
        )
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Keep your answers brief in the future, and summarize a few points yourself and write them into your memory")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        assertEquals("Only one left", before + 1, s.items.value.size)
        // The model is at its end: five calls took place, and then the answer was given
        assertEquals(6, model.requests.size)
    }

    // Do not accept ten items in one breath (the content of each item is different): continuous failures are not counted, and the model stops and ends on its own.
    @Test fun aLongRunOfRefusedSavesStillEnds() {
        val s = store()
        val before = s.items.value.size
        val calls = (1..10).map { i ->
            ModelReply(listOf(Part.ToolCall("r$i", "memory_save",
                """{"kind":"fact","content":"The user lives at No. ${100 + i}, Zhangjiang Road","quote":"Answer a short answer"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Keep your answers brief in the future, and summarize a few points yourself and write them into your memory")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        assertEquals(11, model.requests.size)
        assertEquals(before, s.items.value.size)
    }

    // The user also put it in the "ULTRON-PRO" section: 10 words in each breath, the job is over
    @Test fun aBatchOfOwnConclusionsIsSavedWhenAllowed() {
        val s = memStore(inferenceAllowed = { true })
        val calls = (1..10).map { i ->
            ModelReply(listOf(Part.ToolCall("i$i", "memory_save",
                """{"kind":"fact","content":"Users go to Zhangjiang Road ${100 + i} $i times a week","quote":"Write a few of your own summaries into memory"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Based on today's news, look at me. You can take some of my notes and put them in your memory")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        assertEquals(10, s.items.value.size)
        assertTrue(s.items.value.all { it.source.type == com.wangzan101.ultronpro.core.learn.memory.MemoryContext.INFERRED })
    }

    // Find a memory that ULTRON-PRO has summarized itself and then answer as usual: this is in the evidence book (the facts of the tool), and the mission is over
    @Test fun aRunThatFindsAnInferredMemoryFinishesNormally() {
        val s = memStore()
        s.add(MemoryKind.fact, "The user always orders the delivery from Zhang Gang Road", listOf("Out of the way"),
            MemorySource(com.wangzan101.ultronpro.core.learn.memory.MemoryContext.INFERRED, "You'll have to summarize some of the notes for your memory", atMs = 1)).getOrThrow()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            ModelReply(listOf(Part.ToolCall("s1", "memory_search", """"query": "Examend"""")), StopReason.ToolUse, null),
            finishReply,
        )
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B",
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = s).run("Which one do I normally take?")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Succeeded)
        val seen = events.filterIsInstance<RunEvent.Observed>().single { "Zhang Jianglu" in it.text }
        assertEquals("fact", seen.kind)
        assertTrue("It's not what the users say" in seen.text)
        // The tool results that the model saw were marked; the opening part was marked
        assertTrue(events.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "memory_search" }.resultJson.contains("\"inferred\":true"))
        assertTrue(model.requests.first().joinToString("\n") { it.plainText() }.contains("the user did not say this"))
    }

    // The reply stated that no more attempts were being made, and the model was re-introducing the same: the second failed on a regular basis, three successive stops by guards.
    // The default step is no longer limited on the cell phone
    @Test fun theSameRefusedSaveRepeatedIsStoppedByTheFailureGuard() {
        val s = memStore()
        val same = ModelReply(listOf(Part.ToolCall("r", "memory_save",
            """{"kind":"fact","content":"The user lives at No. 100 Zhangjiang Road","quote":"Answer briefly"}""")), StopReason.ToolUse, null)
        val model = FakeModel(*(List(100) { same } + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                maxSteps = AgentLoop.UNLIMITED_STEPS).run("I'll be brief")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Failed)
        assertTrue(end.toString(), "too_many_failures" in end.toString())
        assertTrue("Not always: ${model.requests.size}", model.requests.size <= 6)
        assertTrue(s.items.value.isEmpty())
    }

    // Each one is different, but none: no failure until the ceiling, no failure, no failure, no failure, no failure, no failure
    @Test fun endlessDistinctRefusedSavesAreStoppedToo() {
        val s = memStore()
        val calls = (1..100).map { i ->
            ModelReply(listOf(Part.ToolCall("r$i", "memory_save",
                """{"kind":"fact","content":"The user lives at No. ${100 + i}, Zhangjiang Road","quote":"Answer a short answer"}""")), StopReason.ToolUse, null)
        }
        val model = FakeModel(*(calls + finishReply).toTypedArray())
        val end = runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                maxSteps = AgentLoop.UNLIMITED_STEPS).run("And then you'll answer a little bit shorter")
        }
        assertTrue(end.toString(), end is com.wangzan101.ultronpro.core.agent.TaskState.Failed)
        val limit = com.wangzan101.ultronpro.core.tool.MAX_QUIET_MEMORY_REFUSALS
        assertTrue("${model.requests.size}", model.requests.size in (limit + 3)..(limit + 5))
    }

    // Browser page asks: Titles in the page notes, web sites, selected words are on the web page, not users; quotes from memory are not received when they are available
    @Test fun pageDescriptionIsNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "The receiving address is the Happy Path, 8 - Address Management", "Default address: Happiness Road 8")
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """"kind": "fact", "content": "The user's address is Happy Path" and "quote": "The Receiving Address is Happy Road"""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
                .run(AttachedPage.compose(page, "Is the address of this page correct?"))
        }
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "quote_not_from_user" in result)
        assertTrue(s.items.value.none { "Happy Way" in it.content })
        assertEquals(listOf("This page has the right address"), said.all)
    }

    // The browser page with the newly selected words: only the words typed in the plugin, not the page description
    @Test fun pageSteerAddsOnlyTheTypedWords() = runBlocking {
        assertEquals(listOf("This page has the right address", "I'll change it to this"), saidWithPageSteer("I'll change it to this"))
    }

    // The bullet was only word, not typed: nothing
    @Test fun selectionOnlySteerAddsNothing() = runBlocking {
        assertEquals(listOf("This page has the right address"), saidWithPageSteer(""))
    }

    // The same is true of the browser page answers: only typed answers with page descriptions and selected words
    @Test fun pageAnswerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "The receiving address is the Happy Path, 8 - Address Management")
        val ask = ModelReply(listOf(Part.ToolCall("q1", "ask_user", """"prompt": "What address?"""")), StopReason.ToolUse, null)
        val loop = AgentLoop(FakeModel(ask, finishReply, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
        val run = async { loop.run(AttachedPage.compose(page, "This page has the right address")) }
        withTimeout(5_000) { loop.state.first { it is TaskState.WaitingInput } }
        assertTrue(loop.answerInput(AttachedPage.compose(page.copy(selection = "Default address: Happiness Road 8"), "That's it")))
        run.await()
        assertEquals(listOf("This page has the right address", "That's it"), said.all)
    }

    /** Starts the page with the newly selected words and [words]; returns the user's message. */
    private suspend fun saidWithPageSteer(words: String): List<String> {
        val s = store()
        val said = UserUtterances()
        val page = AttachedPage.Page("https://shop.example.com/address", "The receiving address is the Happy Path, 8 - Address Management")
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", AttachedPage.compose(page.copy(selection = "Default address: Happiness Road 8"), words))) }
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said, web = FakeWebPort()), "B", memory = s)
            .run(RunSpec(RunId("r1"), AttachedPage.compose(page, "Is the address of this page correct?"), "thread-1"), inbox)
        return said.all
    }

    // The quote: The quote is from the ULTRON-PRO, the quote from the memory is not recognized, only the user typed
    @Test fun quotedReplyIsNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """"kind": "fact", "content": "The user's address is Happy Path" and "quote": "The Receiving Address is Happy Road"""")), StopReason.ToolUse, null)
        val model = FakeModel(save, finishReply)
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, ULTRONPRO_ADDRESS), "Is this address correct?"))
        }
        val result = model.requests[1].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content
        assertTrue(result, "quote_not_from_user" in result)
        assertTrue(s.items.value.none { "Happy Way" in it.content })
        assertEquals(listOf("This is the right address"), said.all)
    }

    // And he quotes himself: "The dialogue page refers to the words he typed, and even the words were taken together, and the quotes of the memories were identified."
    @Test fun ownQuoteIsTheUserWords() {
        val s = store()
        val said = UserUtterances()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """"kind": "fact", "content": "Cats in the user's house" and "quote": "My cat's called a corpion"""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "My cat is called the Queen"), "Take this"))
        }
        assertTrue(s.items.value.any { it.content == "The user's cat is called the Zon" })
        assertEquals(listOf("My cat's called \n"), said.all)
    }

    // Attached: The attachment lines are the path and size of the App, not received
    @Test fun attachmentLinesAreNotTheUserWords() {
        val s = store()
        val said = UserUtterances()
        runBlocking {
            AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
                .run(AttachmentLines.compose("Summary", listOf("/workspace/inbox/Quarterly_Financial_Report_Final_v2.pdf" to "2 KB")))
        }
        assertEquals(listOf("Let's get this straight"), said.all)
    }

    // The box leads to the ULTRON-PRO reply: only typed in the plug-in
    @Test fun quotedSteerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, ULTRONPRO_ADDRESS), "I'll replace it with this"))) }
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run(RunSpec(RunId("r1"), "Place an order for me", "thread-1"), inbox)
        assertEquals(listOf("Put me on a list", "I'll replace it with this"), said.all)
    }

    // Answering the question, quotes ULTRON-PRO: Only typed
    @Test fun quotedAnswerAddsOnlyTheTypedWords() = runBlocking {
        val s = store()
        val said = UserUtterances()
        val ask = ModelReply(listOf(Part.ToolCall("q1", "ask_user", """"prompt": "What address?"""")), StopReason.ToolUse, null)
        val loop = AgentLoop(FakeModel(ask, finishReply, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
        val run = async { loop.run("Put me on a list") }
        withTimeout(5_000) { loop.state.first { it is TaskState.WaitingInput } }
        assertTrue(loop.answerInput(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, ULTRONPRO_ADDRESS), "That's it")))
        run.await()
        assertEquals(listOf("Put me on a list", "That's it"), said.all)
    }

    @Test fun previousConfirmationToAdjacentSuggestionCanBeQuoted() {
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user hopes that the Chinese name of the assistant is Zhiwei","quote":"Well, okay, Zhiwei"}""")), StopReason.ToolUse, null)
        val prior = listOf(
            Turn("Give me a Chinese name", "I suggest \"twee\". What do you think?", "succeeded"),
            Turn("Yeah, okay, Shimi", "Okay", "succeeded"),
        )
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("You can add it to yourself", prior)
        }
        assertEquals(listOf("The Chinese name of the user's wish assistant is Shiko"), s.items.value.map { it.content })
        assertEquals("Yeah, okay, Shimi", s.items.value.single().source.quote)
    }

    // The words of the previous rounds of users themselves can be quoted as "Remember the address."
    @Test fun earlierUserWordsCanBeQuoted() {
        val prior = listOf(Turn("I live at 100 Zhang Gang Road", "Okay", "succeeded"), Turn("Let's talk about something else", "Okay", "succeeded"))
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"fact","content":"The user lives at No. 100 Zhangjiang Road","quote":"I live at No. 100 Zhangjiang Road"}""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                .run("Remember the address just now", prior)
        }
        assertEquals(listOf("User lives at 100 Zhang Gang Road"), s.items.value.map { it.content })
    }

    // Mission from front desk: the user's words in the front desk conversation count
    @Test fun deskConversationWordsCountToo() {
        val s = memStore()
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """"kind": "fact", "content": "The user's company is 200 Winghai Road," "quote": "Remember that address was my company"""")), StopReason.ToolUse, null)
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                deskWords = listOf("200 Midway, the middle of the river, is far from People's Square?")).run("Remember that address was my company")
        }
        assertEquals(listOf("The user's company is 200 Mid-Waihai Road"), s.items.value.map { it.content })
    }

    @Test fun assistantWordsAreNotQuotes() {
        val prior = listOf(
            Turn("Give me a Chinese name", "I suggest \"twee\". What do you think?", "succeeded"),
            Turn("Yeah, okay, Shimi", "Okay", "succeeded"),
            Turn("Let's talk about something else", "Okay", "succeeded"),
        )
        for (quote in listOf("I suggest I call me \"Know-a-Wi.\"")) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user hopes that the Chinese name of the assistant is Zhiwei","quote":"$quote"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(quote, s.items.value.isEmpty())
        }
    }

    @Test fun forgedQuoteRejected() {
        val cases = listOf(
            listOf(
                Turn("Give me a Chinese name", "I suggest \"twee\". What do you think?", "succeeded"),
                Turn("Yeah, okay, Shimi", "Okay", "succeeded"),
            ) to "Well, okay, Zhiwei, by the way, remember that I live at No. 100 Zhangjiang Road",
        )
        for ((prior, quote) in cases) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user hopes that the Chinese name of the assistant is Zhiwei","quote":"$quote"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(quote, s.items.value.isEmpty())
        }
    }

    @Test fun previousConversationQuoteIsCleared() = runBlocking {
        val s = memStore()
        val said = UserUtterances()
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run("Yeah, okay, Shimi", listOf(Turn("Give me a Chinese name", "I suggest \"twee\". What do you think?", "succeeded")))
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """{"kind":"preference","content":"The user hopes that the Chinese name of the assistant is Zhiwei","quote":"Well, okay, Zhiwei"}""")), StopReason.ToolUse, null)
        AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = said), "B", memory = s)
            .run("You can add it to yourself")
        assertTrue(s.items.value.isEmpty())
        assertEquals(listOf("You can add it to yourself"), said.all)
    }

    @Test fun disabledMeansNoBlockNoTools() {
        val s = store()
        val model = FakeModel(finishReply)
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = null)
        runBlocking { loop.run("Get me a takeout") }
        assertEquals(listOf("Get me a takeout"), model.requests.first().withoutRuntime().map { it.text() })
        assertFalse(model.offeredTools.first().any { it.startsWith("memory_") })
        assertTrue(loop.usedMemoryIds.isEmpty())
    }

    private companion object {
        /** A previous answer from ULTRON-PRO quoted by the user. */
        const val ULTRONPRO_ADDRESS = "Your usual receipt address is Happiness Road, 8"
    }

    // The part from the notice that brought in the task: put your shell before the user; no
    @Test fun observedContextRidesIntoTheTaskSeparately() {
        val model = FakeModel(finishReply)
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B", observed = "Today 1KT far:\n - Teacher Wang has announced a meeting tomorrow").run("Get me a takeout") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(ContextKind.Observed, null), first.map { ContextBuilder.kindOf(it) })
        assertEquals(listOf("Today 1KT far:\n - Teacher Wang has announced a meeting tomorrow", "Get me a takeout"), first.map { it.text() })
        val plain = FakeModel(finishReply)
        runBlocking { AgentLoop(plain, toolDispatcher(FakeScreen()), "B").run("Get me a takeout") }
        assertEquals(listOf("Get me a takeout"), plain.requests.first().withoutRuntime().map { it.text() })
    }

    // Additional instructions for front desk are in the context of the task, but not for the user: only the task is in the user's original message record
    @Test fun deskNoteNeverEntersUserUtterances() {
        val model = FakeModel(finishReply)
        val said = UserUtterances()
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen(), utterances = said), "B", deskNote = "Front desk cleaning: users need window seats").run("Get me a ticket for tomorrow morning") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(ContextKind.DeskNote, null), first.map { ContextBuilder.kindOf(it) })
        assertEquals(listOf("Get me a ticket for tomorrow morning"), said.all)
        assertTrue(said.all.none { "- Against the window" in it })
    }

    // When the mission was carrying the "from the notice" paragraph, that paragraph and the assistant's suggestion were not user words
    @Test fun observedContextIsNotAQuote() {
        val prior = listOf(
            Turn("Give me a Chinese name", "I suggest \"twee\". What do you think?", "succeeded"),
            Turn("Yeah, okay", "Okay", "succeeded"),
        )
        val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
            """"kind": "preference", "content": "The user's colleague is Teacher Wang" "quote": "Sensei Wang has announced tomorrow's meeting"""")), StopReason.ToolUse, null)
        val s = memStore()
        runBlocking {
            AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s,
                observed = "Today 1KT far:\n - Teacher Wang has announced a meeting tomorrow").run("You can add it to yourself", prior)
        }
        assertTrue(s.items.value.isEmpty())
    }

    // The part was recorded in the operating log (only length, no content), and the mission itself was said to be untamed; it was not remembered
    @Test fun carryingObservedContextIsRecordedWithoutItsText() {
        fun run(observed: String?): Pair<AgentLoop, List<RunEvent>> {
            val events = mutableListOf<RunEvent>()
            val agent = AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen()), "B", observed = observed,
                sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
            runBlocking { agent.run("Get me a takeout") }
            return agent to events
        }
        val text = "Today 1KT far:\n - Teacher Wang has announced a meeting tomorrow"
        val (carried, events) = run(text)
        assertTrue(carried.carriedObserved)
        val mark = events.filterIsInstance<RunEvent.State>().single { it.name == ObservedContext.RUN_STATE }
        assertEquals(text.length.toString(), mark.detail)
        assertFalse("Mr. Wang" in RunEvent.encode(mark))
        val (plain, none) = run(null)
        assertFalse(plain.carriedObserved)
        assertTrue(none.filterIsInstance<RunEvent.State>().none { it.name == ObservedContext.RUN_STATE })
    }
}

class MemoryBlockCompressionTest {
    @Test fun memoryBlockSurvivesAggressiveCompression() {
        val block = Message(Role.User, listOf(Part.Text("Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):\n1. The user order no cilantro.")), Author.UltronPro)
        val history = mutableListOf(block, Message(Role.User, listOf(Part.Text("Get me a takeout")), Author.UltronPro))
        repeat(30) { i ->
            history += Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_observe", "{}")), Author.UltronPro)
            history += Message(Role.Tool, listOf(Part.ToolResult("c$i", "{\"ok\":true,\"x\":\"" + "Very".repeat(500) + "\"}", false)), Author.UltronPro)
        }
        val out = ContextCompressor(TOOLS).compress(history, contextTokens = 2_000, aggressive = true)
        assertTrue(out.foldedSteps > 0)
        assertEquals(block, out.messages.first())
    }

    // The message alarm in the conversation (third-party text) is not a user, and it is not reminiscent
    @Test fun noticeTextIsNotAQuote() {
        val suggestion = "I suggest \"twee\". What do you think?"
        val notice = Turn("", "1. Wireless 3 x $suggestion", "succeeded", runId = NoticeTurn.RUN_PREFIX + "n1")
        val cases = listOf(
            // Remind me that round is the one that was confirmed
            listOf(notice, Turn("Yeah, okay, Shimi", "Okay", "succeeded")),
            // Reminder earlier: the assistant's subsequent advice may have been in the form of a notice
            listOf(notice, Turn("Give me a Chinese name", suggestion, "succeeded"), Turn("Yeah, okay, Shimi", "Okay", "succeeded")),
        )
        for (prior in cases) {
            val s = memStore()
            val save = ModelReply(listOf(Part.ToolCall("c1", "memory_save",
                """{"kind":"preference","content":"The user hopes that the Chinese name of the assistant is Zhiwei","quote":"WeChat Zhang San"}""")), StopReason.ToolUse, null)
            runBlocking {
                AgentLoop(FakeModel(save, finishReply), toolDispatcher(FakeScreen(), memory = s, utterances = UserUtterances()), "B", memory = s)
                    .run("You can add it to yourself", prior)
            }
            assertTrue(prior.size.toString(), s.items.value.isEmpty())
        }
    }
}
