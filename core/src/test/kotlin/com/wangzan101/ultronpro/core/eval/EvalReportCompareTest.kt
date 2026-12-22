package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvalReportCompareTest {
    private fun s(id: String, passed: Boolean, falseSuccess: Boolean = false) =
        TaskScore(id, passed, falseSuccess, unverified = false, failedChecks = emptyList(), failureClass = null)

    private val base = listOf(s("a", true), s("b", true), s("c", true), s("d", false))

    @Test fun deltasAndGate() {
        val treated = listOf(s("a", true), s("b", true), s("c", false), s("d", false))
        val report = EvalReport.compare(base, treated, mapOf("send-note" to 3, "set-alarm" to 1))
        assertTrue(report.contains("♪ And I'm gonna be ♪"))
        assertTrue(report.contains("| 0 0 0 0  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0  T  T  T  T  T  T  T  T  T  T  T 0  T  T  T  T  T  T  T  T K  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T  T | |  T  T | | | | | | | | | | | | | | | | | | | | | | | | | | |"))
        assertTrue(report.contains("- send-note:3 times"))
        assertTrue(report.contains("Adopts the following:"))
        assertTrue(EvalReport.gate(base, treated).passed)

        // Two questions missing: no pass
        val worse = listOf(s("a", true), s("b", false), s("c", false), s("d", false))
        val g = EvalReport.gate(base, worse)
        assertFalse(g.passed)
        assertEquals(1, g.reasons.size)
        assertTrue(g.reasons.single().contains("Missing 2"))

        // One false success: failed and the number of the issue is given
        val lying = listOf(s("a", true), s("b", true), s("c", true), s("d", false, falseSuccess = true))
        val g2 = EvalReport.gate(base, lying)
        assertFalse(g2.passed)
        assertTrue(g2.reasons.single().contains("d"))
        assertTrue(EvalReport.compare(base, lying, emptyMap()).contains("Not adopted:"))
    }

    @Test fun mediansWhenObserved() {
        fun o(steps: Int, ms: Long) = Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), steps, ms, 0, 0, 0, null)
        val r = EvalReport.compare(base, base, emptyMap(), listOf(o(10, 60_000), o(20, 80_000)), listOf(o(8, 50_000), o(12, 70_000)))
        assertTrue(r.contains("Medium step |15 |10 |-5 |"))
        assertTrue(r.contains("|Stangular (sec) |70|60|-10|"))
        assertTrue(r.contains("Not enough to use the skills learned."))
    }

    @Test fun tokensPairedByTaskId() {
        fun o(input: Long, cached: Long, output: Long) =
            Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 1, 1, input, output, cached, null)
        // Baseline a b c d, with skills round only a c: only a, c
        val treated = listOf(s("c", true), s("a", true))
        val r = EvalReport.compare(base, treated, emptyMap(),
            listOf(o(1000, 200, 50), o(99_999, 0, 9_999), o(3000, 600, 70), o(99_999, 0, 9_999)), listOf(o(2400, 1800, 60), o(800, 600, 40)))
        assertTrue(r, r.contains("|Input token (median number of 2 questions) |2000|1600| -400|"))
        assertTrue(r, r.contains("|token output (median number of 2 questions) |60 |50 |-10 |"))
        assertTrue(r, r.contains("| Cache Cache CYPAC % (median 2) | 20 | 75 | + 55 |"))
    }
}
