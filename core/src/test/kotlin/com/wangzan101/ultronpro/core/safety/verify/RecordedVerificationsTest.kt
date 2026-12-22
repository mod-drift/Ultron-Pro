package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordedVerificationsTest {
    private var t = 0L
    private fun reply(step: Int, tool: String?, answer: String = "a$step") =
        RunEvent.ModelReply(++t, step, "", tool, if (tool == "finish") """{"answer":"$answer"}""" else "{}", null, null, null)
    private fun result(step: Int, tool: String) = RunEvent.ToolResult(++t, step, tool, """{"ok":true}""", null, null)
    private fun verifier(step: Int? = null) = RunEvent.Verifier(++t, "fail", "{}", step)

    // Normal step: verification before finish returns; last round: after. Both sequences are mixed in one record and each one is also assigned to each other
    @Test fun legacyRecordsPairEitherOrder() {
        val ev = listOf(
            reply(1, "phone_observe"), result(1, "phone_observe"),
            verifier(), reply(2, "finish"), result(2, "finish"),
            reply(3, "phone_observe"), result(3, "phone_observe"),
            reply(4, "finish"), result(4, "finish"), verifier(),
        )
        assertEquals(listOf(2 to 3, 9 to 7), RecordedVerifications.pairs(ev))
    }

    //Two finishes are next to each other: the one that checks first and then writes down the reply will not be assigned to the previous finish.
    @Test fun backToBackFinishesDoNotSwap() {
        val ev = listOf(verifier(), reply(1, "finish"), result(1, "finish"), verifier(), reply(2, "finish"), result(2, "finish"))
        assertEquals(listOf(0 to 1, 3 to 4), RecordedVerifications.pairs(ev))
    }

    @Test fun stepPairsRegardlessOfPosition() {
        // With step: The last round of verifications is matched with other finishs
        val ev = listOf(reply(1, "finish"), result(1, "finish"), verifier(1), reply(2, "finish"), verifier(2))
        assertEquals(listOf(2 to 0, 4 to 3), RecordedVerifications.pairs(ev))
    }

    @Test fun evidenceExcludesTheCheckedFinishItself() {
        val ev = listOf(reply(1, "phone_observe"), result(1, "phone_observe"), reply(2, "finish"), result(2, "finish"), verifier(2))
        val (v, f) = RecordedVerifications.pairs(ev).single()
        assertEquals(listOf(ev[0], ev[1]), RecordedVerifications.before(ev, v, f))
    }
}
