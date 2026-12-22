package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertTrue
import org.junit.Test

class EvalReportTimingTest {
    private fun pair(id: String, calls: Int, input: Long, cached: Long, modelMs: Long, toolMs: Long) =
        TaskScore(id, true, false, false, emptyList(), null) to
            Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), calls, 10_000, input, 10, cached, null,
                modelCalls = calls, modelMs = modelMs, toolMs = toolMs)

    @Test fun reportsCallMedianAndCacheRatio() {
        val scores = listOf(
            pair("a", 4, 400, 100, 5_000, 2_000),
            pair("b", 6, 300, 50, 5_000, 2_000),
            pair("c", 10, 300, 100, 5_000, 1_000),
        )
        val md = EvalReport.markdown("r1", "m", scores, emptyList(), null, flags = "inlineScreen,replay")
        assertTrue(md, "Medium number of calls for the |6 |" in md)
        assertTrue(md, "Number of calls for the | model" in md)
        assertTrue(md, "| Cache KID (cached/input) | 25.0% |" in md)
        // Total time-consuming 30 seconds: Model 15 seconds, tool 5 seconds
        assertTrue(md, "| Model waiting to be proportional | 50.0% |" in md)
        assertTrue(md, "|Applicable tool execution ratio |16.7%|" in md)
        assertTrue(md, "♪ Back to the hit ♪" in md)
        assertTrue(md, "♪ Back to back ♪" in md)
        assertTrue(md, "inlineScreen,replay" in md)
    }

    // The ratio is 100%: models, tools are not "other users like /"; write "(no data available)" when not measured for rhythm stop
    @Test fun sharesSumToHundredWithOtherRow() {
        val scores = listOf(pair("a", 4, 400, 100, 5_000, 2_000), pair("b", 6, 300, 50, 5_000, 2_000), pair("c", 10, 300, 100, 5_000, 1_000))
        val md = EvalReport.markdown("r1", "m", scores, emptyList(), null)
        assertTrue(md, "| Proportion of other / users | 33.3% |" in md)
        assertTrue(md, "♪ Where the rhythm stops ♪" in md)
    }

    // Replay assessment: variable hit, handed over and returned; original title is separate, no indicator
    @Test fun replayRatesAndOriginalsSection() {
        fun v(id: String, passed: Boolean, hits: Int, backs: Int) = TaskScore(id, passed, false, false, emptyList(), null) to
            Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 2, 10_000, 0, 0, 0, null, replayHits = hits, replayHandBacks = backs)
        val scores = listOf(v("a~v1", true, 1, 0), v("a~v2", true, 0, 1), v("b~v1", false, 0, 1), v("b~v2", true, 0, 0))
        val md = EvalReport.markdown("r", "m", scores, emptyList(), null, originals = listOf(pair("a", 4, 1, 0, 1, 1)))
        assertTrue(md, "| Return hit rate (the question of which the route is completed) | 1/4 (25.0%)|" in md)
        assertTrue(md, "| Return rate (problem for intermediate return model) | 2/4 (50.0%) |" in md)
        assertTrue(md, "|1/2 (50.0%) |" in md)
        assertTrue(md, "# Title (take down route, not counting indicators above)" in md)
        assertTrue(md, "Run live 4" in md)
    }
}
