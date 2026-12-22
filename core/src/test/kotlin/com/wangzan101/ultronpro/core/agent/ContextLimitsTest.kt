package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.OutputLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trigger point is just not lower than the minimum window of [trigger] (the trigger point does not decrease monotonically with the window). */
internal fun windowFor(trigger: Int): Int {
    var lo = 1
    var hi = 100_000_000
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (ContextLimits.of(mid).trigger >= trigger) hi = mid else lo = mid + 1
    }
    return lo
}

/** The estimate of the entire request before calibration (message + fixed overhead, multiplied by [ContextCompressor.UNCALIBRATED_SCALE]). */
internal fun uncalibrated(ms: List<Message>, overhead: Int = 0) = UsageMeter.of(ms, overhead, ContextCompressor.UNCALIBRATED_SCALE)

class ContextLimitsTest {
    @Test fun smallLocalWindow32k() {
        val l = ContextLimits.of(32_000)
        // Output pre-sets 8K (one quarter of window), residual 6K (one quarter available)
        assertEquals(24_000, l.usable)
        assertEquals(6_000, l.margin)
        assertEquals(18_000, l.trigger)
        assertEquals(12_000, l.target)
        // Fixed cost 11K is counted in the whole request, no more second button from the trigger point: the message is available and no more pressure will be placed on the start of the game
        assertTrue(l.trigger - 11_000 >= 7_000)
    }

    @Test fun commonWindow128k() {
        val l = ContextLimits.of(128_000)
        // Unknown response limit for model: set default 32K (one quarter of window is also 32K)
        assertEquals(96_000, l.usable)
        assertEquals(83_000, l.trigger)
        assertEquals(48_000, l.target)
    }

    @Test fun hugeWindow1m() {
        val l = ContextLimits.of(1_000_000)
        assertEquals(968_000, l.usable)
        assertEquals(955_000, l.trigger)
        assertEquals(484_000, l.target)
    }

    @Test fun outputReserveIsTheRequestsMaxOutput() {
        // The maximum number of responses to the request is the same (OutputLimit): the small maximum is used as specified in the information, with a large ceiling ceiling, and the small window does not exceed one quarter
        for ((window, maxOutput) in listOf(200_000 to 8_000, 1_000_000 to 128_000, 32_000 to 64_000, 200_000 to null)) {
            assertEquals("$window/$maxOutput", window - OutputLimit.of(window, maxOutput), ContextLimits.of(window, maxOutput = maxOutput).usable)
        }
        assertEquals(192_000, ContextLimits.of(200_000, maxOutput = 8_000).usable)
        assertEquals(1_000_000 - OutputLimit.CAP, ContextLimits.of(1_000_000, maxOutput = 128_000).usable)
    }

    @Test fun triggerNeverBelowFloorNorAboveUsable() {
        for (w in listOf(100, 1_000, 4_096, 8_192, 32_000, 128_000, 1_000_000)) {
            val l = ContextLimits.of(w)
            assertTrue("$w", l.trigger >= w * ContextLimits.MIN_TRIGGER_SHARE && l.trigger <= l.usable)
            assertTrue("$w", l.target < l.trigger)
        }
        // Trigger points by model: limit to the bottom limit and available window; target drops
        assertEquals(16_000, ContextLimits.of(32_000, triggerOverride = 1_000).trigger)
        assertEquals(24_000, ContextLimits.of(32_000, triggerOverride = 99_999).trigger)
        val low = ContextLimits.of(1_000_000, triggerOverride = 600_000)
        assertEquals(600_000, low.trigger)
        assertEquals(484_000, low.target)
        assertEquals(0, ContextLimits.of(0).trigger)
    }
}
