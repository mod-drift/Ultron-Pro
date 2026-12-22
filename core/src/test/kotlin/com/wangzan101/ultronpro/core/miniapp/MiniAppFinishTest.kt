package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import com.wangzan101.ultronpro.core.testing.answerReply
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/**
 * After small applications are stored and written, the model takes end_not_done to "end": "The mission is completed, and no failure is required." The mission is not completed (real machine receipt KK1KT).
 * Now, let's just remind you that end_not_done is not working; it's working, and you answer it in words. You do it again before you do it.
 */
class MiniAppFinishTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askUltronPro(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    private fun call(id: String, name: String, args: String) =
        ModelReply(listOf(Part.ToolCall(id, name, args)), StopReason.ToolUse, null)

    private fun endNotDone(id: String, message: String) = call(id, "end_not_done", """{"message":"$message"}""")

    private fun add(id: String, app: String) = call(id, "miniapp_run", """"id": "$app", "action": "add", "params": "amount": "32", "note": "Lunn" }""")

    private fun ledger() =
        store.create(parseManifest(LEDGER_JSON).getOrThrow(), mapOf("ui/index.html" to LEDGER_HTML.toByteArray()), AppOrigin.Own, null).id

    private fun run(vararg replies: ModelReply): Pair<FakeModel, TaskState> = runWithin(null, *replies)

    /** Use the default number of steps when [maxSteps] is null. */
    private fun runWithin(maxSteps: Int?, vararg replies: ModelReply): Pair<FakeModel, TaskState> {
        val spec = RunSpec(RunId("r1"), "Lunch spent 32", "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val model = FakeModel(*replies)
        val tools = toolDispatcher(LocScreen(), runSpec = spec, miniapps = port)
        val loop = if (maxSteps == null) AgentLoop(model, tools, "B") else AgentLoop(model, tools, "B", maxSteps = maxSteps)
        val end = runBlocking { loop.run(spec.goal) }
        return model to end
    }

    private fun nudged(model: FakeModel, request: Int) =
        model.requests[request].flatMap { it.parts }.filterIsInstance<Part.Text>().any { Feedback["loop.end_not_done_after_change"] in it.text }

    @Test fun endNotDoneRightAfterAWriteIsQuestionedOnceAndTheAnswerStands() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "The task has been completed and no failure has to be completed."), answerReply("Booked: Lunch 32"))
        assertTrue("I've been reminded", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("Booked: Lunch 32", (end as TaskState.Succeeded).answer)
    }

    @Test fun callingItAgainEndsAsNotDone() {
        val app = ledger()
        val (model, end) = run(add("c1", app), endNotDone("c2", "No budget function"), endNotDone("c3", "No budget function"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun aFailedCallAfterTheWriteEndsAtOnce() {
        val app = ledger()
        val (model, end) = run(add("c1", app),
            call("c2", "miniapp_run", """{"id":"$app","action":"nope","params":{}}"""),
            endNotDone("c3", "There's no such thing"))
        assertEquals(3, model.requests.size)
        assertFalse(nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    @Test fun withoutAMiniAppWriteNothingChanges() {
        val (model, end) = run(endNotDone("c1", "I can't"))
        assertEquals(1, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    // The question is the last step: the end round is still reminded, and the answer is done in words
    @Test fun questionedOnTheLastStepTheCloseoutAnswerStands() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "The task has been completed and no failure has to be completed."), answerReply("Booked: Lunch 32"))
        assertTrue("I've been reminded", nudged(model, 2))
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals("Booked: Lunch 32", (end as TaskState.Succeeded).answer)
    }

    // end_not_done: The end of the round is the end of the scene
    @Test fun endNotDoneAgainInTheCloseoutEndsAsNotDoneWithItsReason() {
        val app = ledger()
        val (model, end) = runWithin(2, add("c1", app), endNotDone("c2", "No budget function"), endNotDone("c3", "No budget function"))
        assertEquals(3, model.requests.size)
        assertTrue(end.toString(), end is TaskState.Failed)
        assertTrue((end as TaskState.Failed).reason, "No budget function" in end.reason)
    }
}
