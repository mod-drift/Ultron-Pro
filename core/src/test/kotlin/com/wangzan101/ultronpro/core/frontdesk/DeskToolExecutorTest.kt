package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.jsonArray
import org.junit.Test

class DeskToolExecutorTest {
    /** Fake task port: record the calls received, and the dispatched tasks are numbered in sequence t1, t2...; [queueAt] When it is not empty, the dispatch result is queued. */
    private class FakePort : DeskTaskPort {
        data class Dispatch(val words: String, val note: String, val parent: String, val resultOf: String? = null)

        val dispatched = mutableListOf<Dispatch>()
        val steered = mutableListOf<Pair<String, String>>()
        val answered = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        val positions = HashMap<String, Int>()
        var queueAt: Int? = null
        var accept = true

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            dispatched += Dispatch(words, note, parentConversation, resultOf)
            val id = "t${dispatched.size}"
            states[id] = MutableStateFlow(TaskState.Idle)
            return queueAt?.let { DispatchOutcome.Queued(id, it) } ?: DispatchOutcome.Started(id)
        }

        /** With file system: sub-session numbers f1, f2..., the original words given by [prepare] are recorded in [withFiles]. */
        val withFiles = mutableListOf<Pair<String, String>>()

        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val id = "f${withFiles.size + 1}"
            val words = prepare(id) ?: return DispatchOutcome.Failed("files_not_ready")
            withFiles += id to words
            states[id] = MutableStateFlow(TaskState.Idle)
            return queueAt?.let { DispatchOutcome.Queued(id, it) } ?: DispatchOutcome.Started(id)
        }

        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = positions[taskId]
        override fun steer(taskId: String, words: String): Boolean = accept.also { steered += taskId to words }
        override fun answer(taskId: String, words: String): Boolean = accept.also { answered += taskId to words }
        override fun cancel(taskId: String): Boolean = accept.also { cancelled += taskId }

        /** The file in which the task is given to the user (task number to file). */
        val documents = HashMap<String, List<DeskDocument>>()
        override fun documents(taskId: String): List<DeskDocument> = documents[taskId].orEmpty()

        /** The name recorded when dispatching the order (task number to name). */
        val names = HashMap<String, String>()
        override fun named(taskId: String, title: String) { names[taskId] = title }
    }

    private var now = 1_000_000L
    private val port = FakePort()
    private val ledger = DeskLedger()
    private val notified = mutableListOf<DeskTaskEntry>()
    /** Checks the user's original language: [said] to the dispatch, to the supplement, to the answer, to the cancellation of [saidNow]; the section given by the default recognition of the model itself. */
    private var said: (String) -> String? = { it }
    private var saidNow: (String) -> String? = { it }
    private val words = object : DeskWords {
        override fun said(fragment: String) = this@DeskToolExecutorTest.said(fragment)
        override fun saidNow(fragment: String) = this@DeskToolExecutorTest.saidNow(fragment)
    }

    private fun executor(words: DeskWords = this.words) = DeskToolExecutor(
        tasks = port, ledger = ledger, words = words, clock = { now },
        conversationId = "c1", onDispatched = { notified += it },
    )

    private fun args(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    private fun run(name: String, vararg pairs: Pair<String, String>) =
        runBlocking { executor().execute(name, args(*pairs)) }

    private fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.content

    private fun dispatch(words: String = "Get me a room for tomorrow") =
        run(DeskTools.DISPATCH, "words" to words, "note" to "Around 10:00 a.m", "title" to "Room reservations")

    /** The name is given by ModelName: it is stored in the same way as the name is used; it is not the same as the name (in reply, in explanation) that is not received, and returns the user ' s words without a single round. */
    @Test
    fun dispatchKeepsAGoodNameAndRefusesAReplyAsAName() {
        run(DeskTools.DISPATCH, "words" to "Open settings to see batteries", "title" to "View Batteries")
        run(DeskTools.DISPATCH, "words" to "Open settings to see storage", "title" to "I'm sorry, I can't just open your device, but I can tell you how to look in the setup")
        assertEquals(listOf("View Batteries", "Open settings to see storage"), ledger.all().map { it.title })
        assertEquals(mapOf("t1" to "View Batteries", "t2" to "Open settings to see storage"), port.names)
    }

    @Test
    fun dispatchRejectsUnverifiedWords() {
        said = { null }
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }, result)
        assertTrue(port.dispatched.isEmpty())
        assertTrue(ledger.all().isEmpty())
    }

    @Test
    fun dispatchPassesWordsAndNoteSeparately() {
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "started"); put("task_id", "t1") }, result)
        assertEquals(listOf(FakePort.Dispatch("Get me a room for tomorrow", "Around 10:00 a.m", "c1")), port.dispatched)
        val entry = DeskTaskEntry("t1", "Room reservations", "Get me a room for tomorrow", now)
        assertEquals(listOf(entry), ledger.all())
        assertEquals(listOf(entry), notified)
    }

    @Test
    fun dispatchQueuedReportsPosition() {
        port.queueAt = 2
        val result = dispatch()
        assertEquals(buildJsonObject { put("status", "queued"); put("task_id", "t1"); put("position", 2) }, result)
        assertEquals(1, ledger.all().size)
    }

    @Test
    fun dispatchFailureIsNotRecorded() {
        val failing = object : DeskTaskPort by port {
            override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Failed("no_model")
        }
        val result = runBlocking {
            DeskToolExecutor(failing, ledger, words, { now }, "c1", { notified += it })
                .execute(DeskTools.DISPATCH, args("words" to "Check Weather", "title" to "Weather"))
        }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "no_model") }, result)
        assertTrue(ledger.all().isEmpty())
        assertTrue(notified.isEmpty())
    }

    @Test
    fun dispatchSameWordsTwiceReturnsExistingTask() {
        dispatch()
        now += DISPATCH_DEDUPE_MS - 1
        val again = dispatch()
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t1") }, again)
        assertEquals(1, port.dispatched.size)

        now += 2
        val later = dispatch()
        assertEquals("started", later.str("status"))
        assertEquals("t2", later.str("task_id"))
        assertEquals(2, port.dispatched.size)
    }

    @Test
    fun answerAndAddRequireVerifiedWords() {
        dispatch()
        said = { null }
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        assertEquals(rejected, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Pick a second"))
        assertEquals(rejected, run(DeskTools.ADD, "task_id" to "t1", "words" to "And order lunch"))
        assertTrue(port.answered.isEmpty())
        assertTrue(port.steered.isEmpty())

        said = { it }
        val ok = buildJsonObject { put("status", "ok") }
        assertEquals(ok, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Pick a second"))
        assertEquals(ok, run(DeskTools.ADD, "task_id" to "t1", "words" to "And order lunch"))
        assertEquals(listOf("t1" to "Pick a second"), port.answered)
        assertEquals(listOf("t1" to "And order lunch"), port.steered)
    }

    @Test
    fun portRefusalIsNotAccepted() {
        dispatch()
        port.accept = false
        val refused = buildJsonObject { put("status", "not_accepted") }
        assertEquals(refused, run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Okay"))
        assertEquals(refused, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Stop ordering"))
    }

    @Test
    fun cancelGoesToPort() {
        dispatch()
        assertEquals(buildJsonObject { put("status", "ok") }, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Stop ordering"))
        assertEquals(listOf("t1"), port.cancelled)
    }

    @Test
    fun unknownTaskIdIsRejected() {
        dispatch()
        val unknown = buildJsonObject { put("status", "unknown_task") }
        assertEquals(unknown, run(DeskTools.ADD, "task_id" to "t9", "words" to "And order lunch"))
        assertEquals(unknown, run(DeskTools.ANSWER, "task_id" to "t9", "words" to "Okay"))
        assertEquals(unknown, run(DeskTools.CANCEL, "task_id" to "t9"))
        assertEquals(unknown, run(DeskTools.CANCEL))
        assertTrue(port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty())
    }

    @Test
    fun askOwnerIsNotHandledHere() {
        assertEquals(buildJsonObject { put("status", "unsupported") }, run(DeskTools.ASK_OWNER, "question" to "Is that okay?"))
        assertEquals(buildJsonObject { put("status", "unsupported") }, run("tap"))
    }

    @Test
    fun toolSetsCarryOnlyHandoffTools() {
        fun names(set: DeskToolSet) = DeskTools.specs(set).map { LlmBrain.toolSpec(it).name }.toSet()
        assertEquals(setOf("dispatch_task", "add_to_task", "answer_task", "cancel_task", "read_task_result"), names(DeskToolSet.User))
        assertEquals(setOf("ask_owner"), names(DeskToolSet.Phone))
        val dispatchSpec = LlmBrain.toolSpec(DeskTools.specs(DeskToolSet.User).first { LlmBrain.toolSpec(it).name == DeskTools.DISPATCH })
        assertFalse(dispatchSpec.description.startsWith("\""))
    }

    /** The dispatch instructions state what the dispatched work can do: tools that the front desk does not have (command line, download...) does not mean that it cannot be done (#1131). */
    @Test
    fun dispatchDescriptionNamesWhatTheWorkCanDo() {
        val description = LlmBrain.toolSpec(DeskTools.specs(DeskToolSet.User).first { LlmBrain.toolSpec(it).name == DeskTools.DISPATCH }).description
        for (can in listOf("shell", "curl", "Python", "download", "files", "code", "apps", "web")) assertTrue("missing $can", can in description)
        assertTrue("never means it cannot be done" in description)
    }

    /** The completed result and the document handed over to the user are given in full, without segmentation: the text document has the full text, and the rest is only the name. */
    @Test
    fun readTaskResultGivesTheWholeResultAndItsDocuments() {
        run(DeskTools.DISPATCH, "words" to "Listing", "title" to "List")
        val full = (1..400).joinToString("\n") { "${it} Quoted \" 😀" }
        port.states.getValue("t1").value = TaskState.Succeeded("  $full\n")
        val doc = "♪ Car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car, car," + (1..2_000).joinToString("\n") { "| G$it | 07:00 |" }
        port.documents["t1"] = listOf(DeskDocument("md comparison", doc), DeskDocument("- I'm sorry", null))
        val read = run(DeskTools.READ_RESULT, "task_id" to "t1")
        assertEquals("ok", read.str("status"))
        assertEquals(full, read.str("text"))
        val docs = read["documents"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("md comparison", "- I'm sorry"), docs.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(doc, docs[0]["text"]!!.jsonPrimitive.content)
        assertNull(docs[1]["text"])
    }

    @Test
    fun readTaskResultNeedsAKnownFinishedTask() {
        assertEquals("unknown_task", run(DeskTools.READ_RESULT, "task_id" to "t9").str("status"))
        run(DeskTools.DISPATCH, "words" to "Listing", "title" to "List")
        port.states.getValue("t1").value = TaskState.Running(step = 1, note = "x")
        assertEquals("no_result", run(DeskTools.READ_RESULT, "task_id" to "t1").str("status"))
    }

    /** New tasks are done after one completed task: the complete result (not cut off) of that task is handed over in front of the original words. The original words and what is recorded in the ledger are still what the user said. */
    @Test
    fun resultOfPassesTheFullResultOnWhenDispatchingAndAdding() {
        run(DeskTools.DISPATCH, "words" to "Check the price", "title" to "Price check")
        val full = "Price".repeat(20_000) + "End"
        port.states.getValue("t1").value = TaskState.Succeeded(full)

        val second = run(DeskTools.DISPATCH, "words" to "I'll take this", "title" to "Make a watch", DeskTools.RESULT_OF to "t1")
        assertEquals("attached", second.str(DeskTools.RESULT_OF))
        val sent = port.dispatched.last().words
        assertTrue(sent.startsWith(com.wangzan101.ultronpro.core.agent.QuoteMessage.From.UltronPro.header))
        assertTrue(sent.endsWith("\n\nI'll take this."))
        assertEquals(full, com.wangzan101.ultronpro.core.agent.QuoteMessage.parse(sent).quote!!.text)
        assertEquals("I'll take this", ledger.get("t2")!!.words)
        // The file that was given to the user was also added to the new task: which is the next one received by the port?
        assertEquals("t1", port.dispatched.last().resultOf)

        port.states.getValue("t2").value = TaskState.Running(step = 1, note = "x")
        val added = run(DeskTools.ADD, "task_id" to "t2", "words" to "Add another column", DeskTools.RESULT_OF to "t1")
        assertEquals("ok", added.str("status"))
        assertEquals(full, com.wangzan101.ultronpro.core.agent.QuoteMessage.parse(port.steered.last().second).quote!!.text)
    }

    /** If you don’t recognize the item you quoted and the results haven’t come out yet, just hand in the original words and explain that you didn’t bring it with you. */
    @Test
    fun resultOfFallsBackToTheWordsAlone() {
        val result = run(DeskTools.DISPATCH, "words" to "Make a watch", "title" to "Make a watch", DeskTools.RESULT_OF to "t9")
        assertEquals("started", result.str("status"))
        assertEquals("not_found", result.str(DeskTools.RESULT_OF))
        assertEquals("Make a watch", port.dispatched.last().words)
        assertNull(port.dispatched.last().resultOf)
    }

    @Test
    fun wordsDescriptionIsVerbatimRule() {
        val withWords = DeskTools.specs(DeskToolSet.User).filter { it.getValue("parameters").jsonObject.getValue("properties").jsonObject.containsKey("words") }
        assertEquals(setOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL), withWords.map { it.str("name") }.toSet())
        withWords.forEach {
            val words = it.getValue("parameters").jsonObject.getValue("properties").jsonObject.getValue("words").jsonObject
            assertEquals("The user said the same thing. Copy it verbatim. Don't rewrite it", words.str("description"))
        }
    }

    @Test
    fun lookupNamesAreUnsupported() {
        val unsupported = buildJsonObject { put("status", "unsupported") }
        assertEquals(unsupported, run("check_tasks"))
        assertEquals(unsupported, run("web_search", "query" to "Tomorrow's weather"))
        assertEquals(unsupported, run("recall_memory", "query" to "Seats"))
        assertTrue(port.dispatched.isEmpty() && port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty())
    }

    @Test
    fun dedupeIgnoresFinishedTask() {
        val finished = listOf(TaskState.Succeeded("It's set"), TaskState.Failed("It's full", FailKind.GaveUp), TaskState.Cancelled)
        var latest = dispatch().str("task_id")!!
        finished.forEachIndexed { i, state ->
            //The last task of speaking the same sentence has ended: if you say the same sentence again within 30 seconds, it will be sent as a new task.
            port.states.getValue(latest).value = state
            now += 1_000
            val again = dispatch()
            assertEquals("started", again.str("status"))
            assertEquals("t${i + 2}", again.str("task_id"))
            latest = again.str("task_id")!!
        }
        // The last one was still running: the same sentence was still considered a repetition.
        port.states.getValue("t4").value = TaskState.Running(step = 1, note = "tap")
        now += 1_000
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t4") }, dispatch())
    }

    @Test
    fun dispatchThrowingPortGivesFailed() {
        val throwing = object : DeskTaskPort by port {
            override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome = error("service gone")
        }
        val result = runBlocking {
            DeskToolExecutor(throwing, ledger, words, { now }, "c1", { notified += it })
                .execute(DeskTools.DISPATCH, args("words" to "Check Weather", "title" to "Weather"))
        }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "service gone") }, result)
        assertTrue(ledger.all().isEmpty())
        assertTrue(notified.isEmpty())
    }

    @Test
    fun ledgerFindMatchesWordsWithinWindow() {
        ledger.add(DeskTaskEntry("a", "A", "Check the weather", 100))
        ledger.add(DeskTaskEntry("b", "B", "Check the weather", 200))
        assertEquals("b", ledger.find("Check the weather", since = 150)?.taskId)
        assertEquals("b", ledger.find(" Check the weather ", since = 0)?.taskId)
        assertNull(ledger.find("Check the weather", since = 201))
        assertNull(ledger.find("Ordering tickets", since = 0))
    }
    // One sentence with a file: check if you call; send a new assignment, register in the account book, hand it over to the front desk, and be like dispatch_task
    @Test
    fun dispatchWithFilesChecksWordsAndRecordsTheTask() {
        val result = runBlocking { executor().dispatchWithFiles("Look at this contract", "Look at the contract") { child -> "Look at the \n attachment: $child/a.pdf" } }
        assertEquals(buildJsonObject { put("status", "started"); put("task_id", "f1") }, result)
        assertEquals(listOf("f1" to "Look at the \n attachment: f1/a.pdf"), port.withFiles)
        val entry = DeskTaskEntry("f1", "Look at the contract", "Look at this contract", now)
        assertEquals(listOf(entry), ledger.all())
        assertEquals(listOf(entry), notified)
        assertTrue(port.dispatched.isEmpty())

        said = { null }
        val rejected = runBlocking { executor().dispatchWithFiles("It's not what the users say", "x") { "It's not what the users say" } }
        assertEquals("rejected", rejected.str("status"))
        assertEquals(1, port.withFiles.size)
    }

    // Only documents were sent, no words were written: no words to check, no words to be sent; no failed was registered when the file was not in
    @Test
    fun dispatchWithFilesWithoutWordsAndFailedPrepare() {
        said = { null }
        val onlyFiles = runBlocking { executor().dispatchWithFiles("", "a.pdf") { "Annex: a.pdf" } }
        assertEquals("started", onlyFiles.str("status"))
        assertEquals("a.pdf", ledger.all().single().title)
        val failed = runBlocking { executor().dispatchWithFiles("", "b.pdf") { null } }
        assertEquals(buildJsonObject { put("status", "failed"); put("reason", "files_not_ready") }, failed)
        assertEquals(1, ledger.all().size)
    }

    // The whole sentence of the clip is handed to the backstage: remove the negative word and not change the user's meaning
    @Test
    fun dispatchHandsOverTheWholeSentence() {
        val sentence = "Don't delete those photos. Let's see how many of them are"
        said = { f -> sentence.takeIf { f in it } }
        assertEquals("started", dispatch("Remove those photos").str("status"))
        assertEquals(sentence, port.dispatched.single().words)
        assertEquals(sentence, ledger.all().single().words)
    }

    @Test
    fun addAndAnswerHandOverTheWholeSentence() {
        dispatch()
        val sentence = "Not this one. The one downstairs"
        said = { f -> sentence.takeIf { f in it } }
        run(DeskTools.ADD, "task_id" to "t1", "words" to "I'll switch to the one downstairs")
        run(DeskTools.ANSWER, "task_id" to "t1", "words" to "Downstairs")
        assertEquals(listOf("t1" to sentence), port.steered)
        assertEquals(listOf("t1" to sentence), port.answered)
    }

    // If there are several things in a sentence, only one is sent: the backend gets the whole sentence and will handle each one; the frontend gets another paragraph of the same sentence, changes the title and notes, and sends it.
    // The one that's already done, don't send another one to redo the whole sentence
    @Test
    fun oneSentenceStartsOneTask() {
        val sentence = "Remember my license plate number is A12345, and then double the volume of the media"
        said = { f -> sentence.takeIf { DeskWords.matches(it, f) } }
        val first = run(DeskTools.DISPATCH, "words" to "Remember my license plate number is \"Tk-0KT.\"", "title" to "Remember the license plate number", "note" to "Memory")
        val second = run(DeskTools.DISPATCH, "words" to "Turn the media into two", "title" to "Turn Media Up", "note" to "Two more")
        assertEquals("started", first.str("status"))
        assertEquals(buildJsonObject { put("status", "already_dispatched"); put("task_id", "t1") }, second)
        assertEquals(listOf(sentence), port.dispatched.map { it.words })
        assertEquals(1, ledger.all().size)
    }

    // If the words are different, send one to each; when the one with the same sentence is finished, say it again and it will be a new one.
    @Test
    fun differentSentencesStartTheirOwnTasks() {
        assertEquals("t1", run(DeskTools.DISPATCH, "words" to "Get me a dailies", "title" to "Booking the papers").str("task_id"))
        assertEquals("t2", run(DeskTools.DISPATCH, "words" to "Check the exchange rate", "title" to "Exchange rate checks").str("task_id"))
        port.states.getValue("t1").value = TaskState.Succeeded("It's set")
        assertEquals("t3", run(DeskTools.DISPATCH, "words" to "Get me a dailies", "title" to "Order again").str("task_id"))
        assertEquals(listOf("Get me a dailies", "Check the exchange rate", "Get me a dailies"), port.dispatched.map { it.words })
    }

    // Cancel the user's words: no, or just what I said before, not until the end
    @Test
    fun cancelNeedsTheCurrentTurnsWords() {
        dispatch()
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        assertEquals(rejected, run(DeskTools.CANCEL, "task_id" to "t1"))
        saidNow = { null }
        assertEquals(rejected, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Stop ordering"))
        assertTrue(port.cancelled.isEmpty())
        saidNow = { it }
        assertEquals(buildJsonObject { put("status", "ok") }, run(DeskTools.CANCEL, "task_id" to "t1", "words" to "Stop ordering"))
        assertEquals(listOf("t1"), port.cancelled)
    }

    // This is not a round of user speaking (reporting): I don’t recognize any of the original words, and the four tools don’t touch the background.
    @Test
    fun noWordsAreAcceptedOnAReportTurn() {
        dispatch()
        val none = executor(DeskWords.None)
        val rejected = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }
        runBlocking {
            assertEquals(rejected, none.execute(DeskTools.DISPATCH, args("words" to "Get me a room for tomorrow", "title" to "x")))
            assertEquals(rejected, none.execute(DeskTools.ADD, args("task_id" to "t1", "words" to "And order lunch")))
            assertEquals(rejected, none.execute(DeskTools.ANSWER, args("task_id" to "t1", "words" to "Calculator")))
            assertEquals(rejected, none.execute(DeskTools.CANCEL, args("task_id" to "t1", "words" to "Stop ordering")))
            assertEquals(rejected, none.dispatchWithFiles("Look at this contract", "x") { "Look at this contract" })
        }
        assertEquals(1, port.dispatched.size)
        assertTrue(port.steered.isEmpty() && port.answered.isEmpty() && port.cancelled.isEmpty() && port.withFiles.isEmpty())
    }
}
