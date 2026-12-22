package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvalReportTest {
    private val secret = "That's a very specific sentence in the full answer"

    private fun pair(id: String, outcome: String, passed: Boolean, steps: Int, wallMs: Long, falseSuccess: Boolean = false, cls: FailureClass? = null, marker: String? = null) =
        TaskScore(id, passed, falseSuccess, outcome == "unverified", if (passed) emptyList() else listOf("0:answer_contains"), cls, marker) to
            Observed(outcome, secret, listOf("Screen Text"), null, emptyMap(), emptyMap(), steps, wallMs, 1_000_000, 200_000, 400_000, null)

    private val scores = listOf(
        pair("a-ok", "succeeded", true, 4, 10_000),
        pair("b-false", "succeeded", false, 6, 20_000, falseSuccess = true, cls = FailureClass.false_success),
        pair("c-unv", "unverified", false, 8, 30_000, cls = FailureClass.unknown),
        pair("d-write", "succeeded", true, 10, 40_000, marker = "ULTRON-PRO Assessment - r1"),
    )

    @Test fun containsMetricsAndNoAnswers() {
        val md = EvalReport.markdown("r1", "deepseek-flash", scores, listOf("e-xhs" to "com.xingin.xhs not installed"), null)
        assertFalse(secret in md)
        assertFalse("Screen Text" in md)
        listOf("r1", "deepseek-flash", "Performance rate", "2/4", "False success rate", "1/3", "1/4", "Success not verified", "Number of steps", "Time-consuming", "token",
            "false_success", "a-ok", "b-false", "e-xhs", "com.xingin.xhs not installed", "ULTRON-PRO review-r1").forEach {
            assertTrue(it, it in md)
        }
        assertTrue(md, "|Input token|4000000|" in md)
    }

    /** The same section is used to run uncleaned test data (e.g. unexploded small applications) and tags; none of them is written "Nil". */
    @Test fun leftoversListedWithMarkers() {
        val md = EvalReport.markdown("r1", "m", scores, emptyList(), null, leftovers = listOf("ledger-create" to "The small application r1 was not deleted: boom"))
        val section = md.substringAfter("# Test data tag left (to be manually cleaned)")
        assertTrue(section, "- d-write:ULTRON-PRO Assessment - r1" in section)
        assertTrue(section, "- ledger-create: small application \"r1\" (app-1) was not deleted: boom" in section)
        val clean = EvalReport.markdown("r1", "m", scores.take(1), emptyList(), null, leftovers = listOf("x" to "y"))
        assertFalse(clean.substringAfter("# Test data tag left (to be manually cleaned)").contains("None."))
    }

    @Test fun perTaskVerdictShown() {
        val (s, o) = pair("v-ok", "succeeded", true, 4, 10_000)
        val (s2, o2) = pair("v-unv", "unverified", false, 4, 10_000)
        val md = EvalReport.markdown("r1", "m", listOf(s to o.copy(verdict = "pass"), s2 to o2.copy(verdict = "cannot_verify")), emptyList(), null)
        assertTrue(md, "Verification" in md)
        assertTrue(md, md.lines().any { it.startsWith("| v-ok |") && "pass" in it })
        assertTrue(md, md.lines().any { it.startsWith("| v-unv |") && "cannot_verify" in it })
    }

    @Test fun perTaskTokensAndCacheRatio() {
        val (s, o) = pair("t-a", "succeeded", true, 4, 10_000)
        val (s2, o2) = pair("t-b", "succeeded", true, 4, 10_000)
        val md = EvalReport.markdown("r1", "m", listOf(s to o, s2 to o2.copy(inputTokens = 1000, cachedTokens = 900, outputTokens = 7)), emptyList(), null)
        assertTrue(md, md.lines().any { it.startsWith("| t-a |") && it.endsWith("| 1000000 | 40.0% | 200000 |") })
        assertTrue(md, md.lines().any { it.startsWith("| t-b |") && it.endsWith("| 1000 | 90.0% | 7 |") })
        // Summary: weighted hit rate based on token and median rate per subject
        assertTrue(md, "| Cache KID (cached/input) | 40.0% |" in md)
        assertTrue(md, "| Median Cache Cache Rate per %1" in md)
    }

    @Test fun costOnlyWithPrices() {
        val none = EvalReport.markdown("r1", "m", scores, emptyList(), null)
        assertFalse("Cost" in none)
        val priced = EvalReport.markdown("r1", "m", scores, emptyList(), Prices(inputPerM = 1.0, outputPerM = 2.0, cachedPerM = 0.5))
        // Each: Uncached input 0.6M×1 + Cache 0.4M×0.5 + Output 0.2M×2 = 1.2;Four questions. 4.8
        assertTrue("Cost" in priced)
        assertTrue(priced, "4.8" in priced)
    }

    @Test fun medianAndP90() {
        assertEquals(5.0, EvalReport.median(listOf(9.0, 1.0, 5.0)), 0.0)
        assertEquals(2.5, EvalReport.median(listOf(4.0, 1.0, 2.0, 3.0)), 0.0)
        assertEquals(9.0, EvalReport.p90((1..10).map { it.toDouble() }), 0.0)
        assertEquals(7.0, EvalReport.p90(listOf(7.0)), 0.0)
        assertEquals(10.0, EvalReport.p90((1..11).map { it.toDouble() }.reversed()), 0.0)
        val md = EvalReport.markdown("r1", "m", scores, emptyList(), null)
        assertTrue(md, "Medium step |7 |" in md && "P90 | 10 |" in md && "|Stangular (sec) |25 |" in md)
    }

    @Test fun totalWallClockShownWhenGiven() {
        val s = Scoring.score(
            EvalTask(id = "t", goal = "g", apps = emptyList(), category = EvalCategory.Read, expect = Expect.Succeeded, checks = emptyList()),
            Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 1, 60_000, 0, 0, 0, null),
        )
        val o = Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 1, 60_000, 0, 0, 0, null)
        assertFalse("Total Wall clock Time" in EvalReport.markdown("r", "m", listOf(s to o), emptyList(), null))
        val md = EvalReport.markdown("r", "m", listOf(s to o), emptyList(), null, totalWallMs = 90_500, parallel = 2)
        assertTrue(md, "| Wall clock time (sec) | 90.5 |" in md)
        assertTrue(md, "Parallel 2" in md)
    }
}
