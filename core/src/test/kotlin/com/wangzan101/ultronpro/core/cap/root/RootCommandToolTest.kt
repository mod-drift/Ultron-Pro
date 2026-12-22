package com.wangzan101.ultronpro.core.cap.root

import com.wangzan101.ultronpro.core.action.ApprovalSettings
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.assembly.knownToolNames
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Note down the commands that were run; if each one is successful, the output is the command itself. */
private class FakeRoot(var answer: RootRun? = null) : RootPort {
    val ran = mutableListOf<String>()
    override suspend fun run(command: String, timeoutMs: Long): RootRun {
        ran += command
        return answer ?: RootRun.Done(0, false, "out:$command", "", 0, 5)
    }
}

private class Events : RunSink {
    val all = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { all += e }
}

private var seq = 0
private fun root(command: String) = ModelReply(
    listOf(Part.ToolCall("r${++seq}", "root_run_command", JsonObject(mapOf("command" to kotlinx.serialization.json.JsonPrimitive(command))).toString())),
    StopReason.ToolUse, null,
)
private val FINISH get() = answerReply("Okay")

private fun FakeModel.result(i: Int): JsonObject =
    Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject
private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

/**
 * Root command: only register when the port is given; run directly if it is read-only; when asking about changing things, first ask the user with a confirmation card (this is the command on the card),
 * We do not agree to run, we do not agree to run, we do not ask for the self-standing model, we do not ask for people to run.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RootCommandToolTest {
    private fun loop(m: FakeModel, port: RootPort, autonomous: Boolean = false, sink: RunSink = RunSink.NONE) =
        AgentLoop(m, toolDispatcher(FakeScreen(), root = port), "BASE", sink = sink, confirmations = ConfirmationGate(),
            approvals = ApprovalSettings { autonomous })

    /** Run the task once, press [choice] to answer every time it stops at confirmation; return and ask the user several times. */
    private suspend fun TestScope.runAnswering(l: AgentLoop, choice: ConfirmChoice): Int {
        var asked = 0
        val run = async { l.run("t") }
        while (true) {
            advanceUntilIdle()
            if (l.state.value !is TaskState.WaitingConfirmation) break
            asked++
            l.answerConfirmation(choice)
        }
        run.await()
        return asked
    }

    @Test
    fun registeredOnlyWithAPort() {
        assertTrue(toolDispatcher(FakeScreen()).offeredNow(all = true).none { it.name == "root_run_command" })
        val with = toolDispatcher(FakeScreen(), root = FakeRoot())
        assertTrue(with.offeredNow().any { it.name == "root_run_command" })
        // It's recognized in skills, knowledge
        assertTrue("root_run_command" in knownToolNames())
    }

    /** Read-only, run directly, the result will include exit code and output; the user will not be asked, nor will it be recorded as consent. */
    @Test
    fun readOnlyCommandsRunWithoutAsking() = runTest {
        val port = FakeRoot(); val sink = Events()
        val m = FakeModel(root("ls -l /data/data/com.example.app"), FINISH)
        loop(m, port, sink = sink).run("t")
        assertEquals(listOf("ls -l /data/data/com.example.app"), port.ran)
        val r = m.result(1)
        assertEquals("true", r.s("ok"))
        assertEquals("0", r.s("exitCode"))
        assertTrue(r.s("stdout"), "out:ls" in r.s("stdout"))
        assertTrue(sink.all.none { it is RunEvent.Confirmation })
    }

    /** Ask the user first for the command that will be changed; run it after agreeing, and this command will be on the card. */
    @Test
    fun changingCommandsAskFirstAndRunAfterApproval() = runTest {
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/Download/old.apk"), FINISH)
        val l = loop(m, port)
        assertEquals(1, runAnswering(l, ConfirmChoice.Once))
        assertEquals(listOf("rm /sdcard/Download/old.apk"), port.ran)
        assertEquals("true", m.result(1).s("ok"))
    }

    @Test
    fun autonomousModeStillAsksForChangingCommands() = runTest {
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/x"), FINISH)
        val l = loop(m, port, autonomous = true)
        assertEquals(1, runAnswering(l, ConfirmChoice.Deny))
        assertTrue(port.ran.isEmpty())
        assertEquals("confirmation_declined", m.result(1).s("error"))
    }

    /** Run without asking anyone (scheduled, unattended): If it can be changed, it will not run, but if it is read-only, it will still run. */
    @Test
    fun scheduledRunsChangeButGroupChatsDoNot() = runTest {
        // Timed mission is not available: orders will be changed
        val owner = FakeRoot()
        val om = FakeModel(root("rm /sdcard/x"), FINISH)
        loop(om, owner)
            .run(RunSpec(RunId("r"), "t", "th", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)), RunInbox())
        assertTrue(owner.ran.isEmpty())
        assertEquals("approval_unavailable", om.result(1).s("error"))
        // From the group: no change, just read and do
        val port = FakeRoot()
        val m = FakeModel(root("rm /sdcard/x"), root("ls /sdcard"), FINISH)
        val spec = RunSpec(RunId("r2"), "t", "th", provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable, groupChat = true))
        loop(m, port).run(spec, RunInbox())
        assertEquals(listOf("ls /sdcard"), port.ran)
        assertEquals("approval_unavailable", m.result(1).s("error"))
    }

    /** su rejected: tell the model truthfully, do not treat it as a command failure and try again. */
    @Test
    fun deniedSuIsReported() = runTest {
        val m = FakeModel(root("ls /data"), FINISH)
        loop(m, FakeRoot(RootRun.Denied)).run("t")
        val r = m.result(1)
        assertEquals("root_denied", r.s("error"))
        assertFalse(r.s("message").isBlank())
        assertNull(r["stdout"])
    }
}
