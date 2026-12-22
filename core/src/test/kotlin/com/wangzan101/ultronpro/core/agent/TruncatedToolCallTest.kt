package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.testing.assertAnswered
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** The tool call contained in the reply that is truncated by the output upper limit is not executed. */
class TruncatedToolCallTest {
    private val events = mutableListOf<RunEvent>()
    private val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
    private val listApps = Part.ToolCall("apps", "phone_list_apps", "{}")
    private fun loop(model: FakeModel) = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 10, sink = sink)
    private fun executed() = events.filterIsInstance<RunEvent.ToolResult>().map { it.tool }

    @Test fun truncatedCallIsNotRunAndModelRetries() = runTest {
        val model = FakeModel(
            ModelReply(listOf(listApps), StopReason.MaxTokens, null),
            ModelReply(listOf(listApps), StopReason.ToolUse, null),
            answerReply("Completed"),
        )
        assertAnswered("Completed", loop(model).run("Look what we got"))
        val returned = model.requests[1].flatMap { it.parts }.filterIsInstance<Part.ToolResult>().single()
        assertEquals("apps", returned.callId)
        assertTrue(returned.isError)
        assertTrue(ReplyCalls.TRUNCATED_CALL in returned.content)
        // Only the second call was actually made
        assertEquals(listOf("phone_list_apps"), executed())
        assertTrue(events.filterIsInstance<RunEvent.State>().any { it.name == ReplyCalls.TRUNCATED_CALL })
    }

    @Test fun repeatedTruncationEndsTheRun() = runTest {
        val cut = ModelReply(listOf(listApps), StopReason.MaxTokens, null)
        val model = FakeModel(cut, cut, cut, answerReply("This is not where I should be"))
        val end = loop(model).run("Look what we got")
        assertEquals(3, model.requests.size)
        assertTrue(executed().isEmpty())
        assertFalse(end.toString().contains("This is not where I should be"))
    }
}
