package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.agent.NoticeTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Trust
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunRecords
import com.wangzan101.ultronpro.core.run.record.RunSummary
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.ActionPass
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryReadTest {
    private class FakeRecords(val runs: Map<String, List<RunEvent>>) : RunRecords {
        val asked = mutableListOf<String>()
        override suspend fun summary(runId: String) = runs[runId]?.let { RunSummary(runId, "goal", startedAtMs = 1_700_000_000_000) }
        override suspend fun events(runId: String): List<RunEvent> { asked += runId; return runs[runId].orEmpty() }
    }

    private val searchRun = listOf(
        RunEvent.TaskStarted(1, "Check the prices of the three stores", "m"),
        RunEvent.ModelReply(2, 1, "First family first", "web_navigate", "{}", null, null, null),
        RunEvent.Observed(3, 1, "Ace: latte 28", id = 1, source = "web", title = "A store menu", untrusted = true),
        RunEvent.Observed(4, 2, "B: Latte 25", id = 2, kind = ObsKind.Output.wire, source = "sandbox"),
        RunEvent.Observed(5, 3, "Ace: latte 28", id = 3, source = "web", untrusted = true),
        RunEvent.ModelReply(6, 4, "Final answer", null, null, null, null, null),
    )

    private val turns = listOf(
        Turn("Hello", "Hello!", "succeeded"),
        Turn("Check the prices of the three stores", "Canceled", "cancelled", runId = "run-a"),
        Turn("Check again", "I didn't find it", "failed", runId = "run-gone"),
    )

    private fun tools(records: RunRecords?, prior: List<Turn> = turns) =
        toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("now"), "Go on", "thread", priorTurns = prior), runRecords = records)

    private fun call(records: RunRecords, args: String) = runBlocking {
        tools(records).execute(Part.ToolCall("h", HISTORY_READ, args), ActionPass())
    }

    @Test fun offeredOnlyWithRecordsAndRecordedEarlierTurns() {
        val records = FakeRecords(emptyMap())
        assertTrue(HISTORY_READ in tools(records).definitions().map { it.name })
        assertFalse(HISTORY_READ in tools(null).definitions().map { it.name })
        assertFalse(HISTORY_READ in tools(records, prior = emptyList()).definitions().map { it.name })
        assertFalse(HISTORY_READ in tools(records, prior = listOf(Turn("Hello", "Hello!", "succeeded"))).definitions().map { it.name })
    }

    @Test fun listsEarlierTurnsNewestFirst() {
        val r = call(FakeRecords(mapOf("run-a" to searchRun)), "{}").content
        val list = r["turns"] as JsonArray
        assertEquals(3, list.size)
        val first = list[0] as JsonObject
        assertEquals(1, first["turn"]!!.jsonPrimitive.int)
        assertEquals("Check again", first["said"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), first["recorded"])
        val second = list[1] as JsonObject
        assertEquals("cancelled", second["status"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), second["recorded"])
        assertTrue("time" in second)
        assertEquals("Hello", (list[2] as JsonObject)["said"]!!.jsonPrimitive.content)
    }

    @Test fun readsNotesAndGatheredTextOfOneTurn() {
        val tool = call(FakeRecords(mapOf("run-a" to searchRun, "other" to searchRun)), """{"turn":2}""")
        val r = tool.content
        assertEquals(JsonPrimitive(true), r["ok"])
        assertEquals("Check the prices of the three stores", r["said"]!!.jsonPrimitive.content)
        val items = (r["items"] as JsonArray).map { it as JsonObject }
        // Progress statement + two originals; original and unaltered answers not repeated
        assertEquals(listOf("note", "read", "output"), items.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals(3, r["totalItems"]!!.jsonPrimitive.int)
        assertTrue(items[1]["text"]!!.jsonPrimitive.content.startsWith("<untrusted>"))
        assertEquals("A store menu", items[1]["where"]!!.jsonPrimitive.content)
        assertNull(r["nextOffset"])
        // The original text read is submitted for verification and remains untrustworthy on the web page
        assertEquals(listOf("Ace: latte 28", "B: Latte 25"), tool.observations.map { it.text })
        assertEquals(Trust.Untrusted, tool.observations[0].trust)
        assertEquals("history", tool.observations[0].source)
    }

    @Test fun readsStructuredProgressForResuming() {
        val events = listOf(
            RunEvent.ModelReply(2, 1, "First one", "phone_calendar_bulk_insert", "{}", null, null, null),
            RunEvent.Criteria(3, listOf("36 calendar saved"), emptyList(),
                progress = RunEvent.Progress("Scheduled", 12, 36, "Article 12")),
        )
        val r = call(FakeRecords(mapOf("run-a" to events)), """{"turn":2}""").content
        val items = (r["items"] as JsonArray).map { it as JsonObject }
        assertEquals(listOf("note", "progress"), items.map { it["kind"]!!.jsonPrimitive.content })
        val progress = items[1]["text"]!!.jsonPrimitive.content
        assertTrue(progress, "36 calendar saved" in progress)
        assertTrue(progress, "Scheduled 12/36" in progress)
        assertTrue(progress, "boundary: Article 12" in progress)
    }

    @Test fun pagesThroughLongRecords() {
        val big = (1..10).map { RunEvent.Observed(it.toLong(), it, "${it} page " + "Word".repeat(1_900), id = it) }
        val records = FakeRecords(mapOf("run-a" to big))
        val first = call(records, """{"turn":2}""").content
        val firstItems = first["items"] as JsonArray
        assertTrue(firstItems.size in 1..9)
        val next = first["nextOffset"]!!.jsonPrimitive.int
        assertEquals(firstItems.size, next)
        val second = call(records, """{"turn":2,"offset":$next}""").content
        val n = ((second["items"] as JsonArray)[0] as JsonObject)["n"]!!.jsonPrimitive.int
        assertEquals(next, n)
        // There is an upper limit on the length of an original text
        val one = call(FakeRecords(mapOf("run-a" to listOf(RunEvent.Observed(1, 1, "Long".repeat(10_000))))), """{"turn":2}""").content
        assertEquals(HistoryRead.ITEM_CHARS, (((one["items"] as JsonArray)[0] as JsonObject)["text"]!!.jsonPrimitive.content).length)
    }

    @Test fun recordGoneLeavesOnlyTheOutcome() {
        val r = call(FakeRecords(emptyMap()), """{"turn":1}""").content
        assertEquals(JsonPrimitive(true), r["ok"])
        assertEquals(JsonPrimitive(false), r["recorded"])
        assertEquals("I didn't find it", r["outcome"]!!.jsonPrimitive.content)
        assertTrue("message" in r)
        assertFalse("items" in r)
    }

    @Test fun onlyTurnsOfThisConversationCanBeRead() {
        val records = FakeRecords(mapOf("run-a" to searchRun, "other" to searchRun))
        val r = call(records, """{"turn":4}""").content
        assertEquals("turn_not_found", r["error"]!!.jsonPrimitive.content)
        call(records, """{"turn":2}""")
        assertEquals(listOf("run-a"), records.asked)
    }

    // Notification of the round (other App notifications in ULTRON-PRO): The list, the single reading, is marked with untrustworthy marks
    @Test fun noticeTurnOutcomeIsWrappedAsUntrusted() {
        val prior = turns + Turn("", "1. Wireless Zhang Three: Come tomorrow?", "succeeded", runId = NoticeTurn.RUN_PREFIX + "n1")
        fun call(args: String) = runBlocking {
            tools(FakeRecords(emptyMap()), prior).execute(Part.ToolCall("h", HISTORY_READ, args), ActionPass())
        }.content
        val listed = ((call("{}")["turns"] as JsonArray)[0] as JsonObject)
        assertEquals("", listed["said"]!!.jsonPrimitive.content)
        for (outcome in listOf(listed["outcome"]!!.jsonPrimitive.content, call("""{"turn":1}""")["outcome"]!!.jsonPrimitive.content)) {
            assertTrue(outcome, outcome.startsWith(Untrusted.OPEN) && outcome.trimEnd().endsWith(Untrusted.CLOSE))
            assertEquals(outcome, 1, Regex("</untrusted>").findAll(outcome).count())
            assertTrue("Zhang San" in outcome)
        }
        // The other rounds are the same
        assertEquals("I didn't find it", call("""{"turn":2}""")["outcome"]!!.jsonPrimitive.content)
    }

    // Reminder to alert to notice; other rounds are not marked
    @Test fun noticeTurnIsMarked() {
        val prior = turns + Turn("", "1. We're going to write a letter", "succeeded", runId = NoticeTurn.RUN_PREFIX + "n1")
        fun call(args: String) = runBlocking {
            tools(FakeRecords(emptyMap()), prior).execute(Part.ToolCall("h", HISTORY_READ, args), ActionPass())
        }.content
        val list = call("{}")["turns"] as JsonArray
        assertEquals(JsonPrimitive(true), (list[0] as JsonObject)[HistoryRead.NOTICE])
        assertTrue(list.drop(1).none { HistoryRead.NOTICE in (it as JsonObject) })
        assertEquals(JsonPrimitive(true), call("""{"turn":1}""")[HistoryRead.NOTICE])
        assertFalse(HistoryRead.NOTICE in call("""{"turn":2}"""))
    }

    // Check the notification reminder round in the task: the model can get the original text, but the copy written into the running record (can be exported) is not - it is the same in the list and when reading alone;
    // Other times. The only tool in the running log is a resultJson
    @Test fun noticeTurnTextStaysOutOfRunRecordsAndExports() {
        val secret = "PRIVATE_NOTIFICATION_FROM_MOTHER_AT_HOSPITAL"
        val prior = turns + Turn("", "1. Witt", "succeeded", runId = NoticeTurn.RUN_PREFIX + "n1")
        val dispatcher = tools(FakeRecords(emptyMap()), prior)
        for (args in listOf("{}", """{"turn":1}""")) {
            val result = runBlocking { dispatcher.execute(Part.ToolCall("h", HISTORY_READ, args), ActionPass()) }
            assertTrue(args, secret in result.content.toString())
            val emitted = mutableListOf<RunEvent>()
            val recorder = com.wangzan101.ultronpro.core.action.ActionRecorder(object : com.wangzan101.ultronpro.core.run.record.RunSink {
                override fun event(e: RunEvent) { emitted += e }
            })
            recorder.result(1, HISTORY_READ, com.wangzan101.ultronpro.core.tool.Verb.HistoryRead, result.content, JsonObject(emptyMap()), null, null, 0, "model", "h")
            val event = emitted.filterIsInstance<RunEvent.ToolResult>().single()
            val encoded = RunEvent.encode(event)
            assertFalse(args, secret in encoded)
            assertFalse(args, "Mom" in encoded)
            val exported = com.wangzan101.ultronpro.core.remote.RunRecordExport.redact(kotlinx.serialization.json.Json.parseToJsonElement(encoded)).toString()
            assertFalse(args, secret in exported)
            // Rounds, status still in place; results of other rounds recorded
            val recorded = kotlinx.serialization.json.Json.parseToJsonElement(event.resultJson) as JsonObject
            if (args == "{}") {
                val list = recorded["turns"] as JsonArray
                assertEquals(4, list.size)
                assertEquals(JsonPrimitive("succeeded"), (list[0] as JsonObject)["status"])
                assertEquals(JsonPrimitive("I didn't find it"), (list[1] as JsonObject)["outcome"])
            } else {
                assertEquals(JsonPrimitive(1), recorded["turn"])
                assertEquals(JsonPrimitive("succeeded"), recorded["status"])
            }
        }
        // It is not the round of notification reminder: the result will still be remembered during single reading
        val plain = runBlocking { dispatcher.execute(Part.ToolCall("h", HISTORY_READ, """{"turn":2}"""), ActionPass()) }
        val kept = com.wangzan101.ultronpro.core.run.record.Redactor.result(com.wangzan101.ultronpro.core.tool.Verb.HistoryRead, plain.content)
        assertEquals(JsonPrimitive("I didn't find it"), kept["outcome"])
    }

    // Emoji occupies two units: when the tangent point falls in the middle, no half is left (the model reads a question mark), and one space is returned.
    @Test fun aLongUserMessageIsNotCutInsideAnEmoji() {
        val said = "Word".repeat(198) + "🎉" + "There's more behind you"
        val prior = listOf(Turn(said, said, "succeeded", runId = "run-unrecorded"))
        val listed = runBlocking {
            tools(FakeRecords(emptyMap()), prior).execute(Part.ToolCall("h", HISTORY_READ, "{}"), ActionPass())
        }.content
        val first = (listed["turns"] as JsonArray)[0] as JsonObject
        assertEquals("Word".repeat(198) + "…", first["said"]!!.jsonPrimitive.content)
        assertEquals("Word".repeat(198) + "…", first["outcome"]!!.jsonPrimitive.content)
    }

    @Test fun steersAndRecordedItemsAreNotCutInsideAnEmoji() {
        val note = "Word".repeat(1_998) + "🎉" + "There's more behind you"
        val read = "Word".repeat(1_998) + "🎉" + "There's more behind you"
        val events = listOf(
            RunEvent.ModelReply(2, 1, note, "web_navigate", "{}", null, null, null),
            RunEvent.Observed(3, 1, read, id = 1, source = "web", title = "Menu", untrusted = true),
        )
        val prior = listOf(Turn("Check it out", "It's done", "succeeded", runId = "run-a", steers = listOf("Word".repeat(198) + "🎉" + "Back")))
        val r = runBlocking {
            tools(FakeRecords(mapOf("run-a" to events)), prior).execute(Part.ToolCall("h", HISTORY_READ, """{"turn":1}"""), ActionPass())
        }.content
        assertEquals(listOf("Word".repeat(198) + "…"), (r["userAddedDuringTask"] as JsonArray).map { it.jsonPrimitive.content })
        assertEquals(listOf("Word".repeat(1_998) + "…", Untrusted.OPEN + "\n" + "Word".repeat(1_998) + "…\n" + Untrusted.CLOSE),
            (r["items"] as JsonArray).map { (it as JsonObject)["text"]!!.jsonPrimitive.content })
    }
}
