package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.testing.TOOLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextRecoveryTest {
    private val task = Message(Role.User, listOf(Part.Text("Look at every screen")), Author.User)
    private val state = ContextBuilder.envelope(ContextKind.RuntimeState, "Run-time", "Current interface: App com.x\n step: step 3")

    private fun round(n: Int) = listOf(
        Message(Role.Assistant, listOf(Part.ToolCall("c$n", "phone_tap", """♪ "target": "Button $n" ♪""")), Author.UltronPro),
        Message(Role.Tool, listOf(Part.ToolResult("c$n", """{"ok":true,"pad":"${"x".repeat(400)}"}""", false)), Author.UltronPro),
    )

    @Test fun restoresDuplicateUserLinesAndPinnedRule() {
        val user = Message(Role.User, listOf(Part.Text("Look again")), Author.User)
        val rule = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Memory, "User", "Read-only"))), Author.UltronPro)
        assertEquals(listOf(user, user, rule), ContextRecovery.ensure(listOf(user, user, rule), listOf(user)))
    }

    // Run-time status is attached to the end of the plugin; the folding is still counted after it is removed and no more recent news is received
    @Test fun steerWithRuntimeStateStaysInPlaceAfterCompaction() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\nAnd by the way, look at the settings."), Part.Text(state)), Author.User)
        val full = listOf(task) + (1..3).flatMap(::round) + steer + (4..20).flatMap(::round)
        run {
            val compressed = ContextCompressor(TOOLS).compress(full, contextTokens = 1000).messages
            assertTrue(compressed.any { ContextCompressor.HEADER in it.toString() })
            val sent = ContextRecovery.ensure(full, compressed)
            assertEquals(compressed, sent)
            val at = sent.indexOfFirst { m -> m.author == Author.User && "And by the way, look at the settings" in m.toString() }
            assertEquals(1, sent.count { m -> m.author == Author.User && "And by the way, look at the settings" in m.toString() })
            // Until the last steps are retained, the last one remains the latest tool result
            assertTrue(at < sent.indexOfFirst { it.role == Role.Assistant })
            assertEquals(full.last(), sent.last())
        }
    }

    @Test fun genuinelyMissingMessageGoesBackToItsPosition() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\n- I'm gonna change the city."), Part.Text(state)), Author.User)
        val summary = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Notice, "Previous steps", ContextCompressor.HEADER))), Author.UltronPro)
        val full = listOf(task) + round(1) + steer + round(2) + round(3)
        val compressed = listOf(task, summary) + round(2) + round(3)
        val sent = ContextRecovery.ensure(full, compressed)
        assertEquals(listOf(task, summary, ContextBuilder.withoutRuntimeState(steer)) + round(2) + round(3), sent)
    }

    @Test fun neverInsertsBetweenACallAndItsResult() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\nStop.")), Author.User)
        val r2 = round(2)
        // The full history interpolation between call and result (may be written in parallel)
        val full = listOf(task) + r2[0] + steer + r2[1] + round(3)
        val sent = ContextRecovery.ensure(full, listOf(task) + r2 + round(3))
        assertEquals(listOf(task) + r2 + steer + round(3), sent)
    }
}
