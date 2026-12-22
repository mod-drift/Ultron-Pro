package com.wangzan101.ultronpro.task.ui

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.run.record.RunMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunMetricsCopyTest {
    @get:Rule val texts = ChineseTexts()

    @Test fun durations() {
        assertEquals("0 sec", RunMetricsCopy.duration(0))
        assertEquals("3.2 sec", RunMetricsCopy.duration(3_240))
        assertEquals("45 sec", RunMetricsCopy.duration(45_000))
        assertEquals("1 minutes 0 seconds", RunMetricsCopy.duration(59_960))
        assertEquals("2 minutes 13 seconds", RunMetricsCopy.duration(133_000))
        assertEquals("1 hour 5 minutes", RunMetricsCopy.duration(3_900_000))
    }

    @Test fun breakdownShowsSharesTokensAndSteps() {
        val m = RunMetrics(totalMs = 10_000, modelMs = 5_000, observeMs = 2_000, actMs = 1_000, retryWaitMs = 500,
            inputTokens = 12_345, outputTokens = 100, cachedTokens = 10_000, steps = 4, observeCalls = 3, actCalls = 2,
            allCalls = 5, allHttpCalls = 6)
        val rows = RunMetricsCopy.breakdown(m).toMap()
        assertEquals("5 sec. 50%", rows[RunMetricsCopy.MODEL])
        assertEquals("2 sec. 20%", rows[RunMetricsCopy.OBSERVE])
        assertEquals("1 sec. 10%", rows[RunMetricsCopy.ACT])
        assertEquals("2 sec. 20%", rows[RunMetricsCopy.OTHER])
        assertEquals("0.5 sec", rows["♪ of which try again and wait ♪"])
        assertEquals("1.23 10,000", rows["Enter Token"])
        assertEquals("1 10,000", rows["Cache"])
        assertEquals("4 Step", rows["Number of steps"])
        assertEquals("3 times / 2 times", rows["Read screen / operation"])
        assertTrue(rows.getValue("All Logical Calles").startsWith("5 times"))
        assertEquals("6 times", rows["All HTTP requests"])
    }
}
