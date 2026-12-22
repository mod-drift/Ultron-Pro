package com.wangzan101.ultronpro.cap.phone.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMathSpotTest {
    private val w = 320
    private val h = 360

    /** White background; [filled] has an 8×8 dark green square in the center (a checked checkbox after the indented preview frame). */
    private fun frame(filled: Boolean): (Int, Int) -> Int {
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        if (filled) for (y in 176 until 184) for (x in 156 until 164) px[y * w + x] = 0xFF107C10.toInt()
        return { x, y -> px[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)] }
    }

    @Test fun spotIsCentredOnThePoint() {
        val s = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        assertEquals(FrameMath.SPOT_SAMPLES * FrameMath.SPOT_SAMPLES, s.size)
        // Point spreads from square to square: center is dark, corner is white
        assertTrue("${s[12]}", s[12] < 100)
        assertTrue("${s[0]}", s[0] > 200)
        assertTrue("${s[24]}", s[24] > 200)
    }

    // The whole screen is a new 3 grid: a check box only moves a 1 grid, which is not recognized; the small piece of the light recognizes it
    @Test fun aSmallSolidChangeIsSeenByTheSpotButNotByTheGrid() {
        val before = frame(filled = false)
        val after = frame(filled = true)
        assertFalse(FrameMath.differs(FrameMath.lumaGrid(w, h, before), FrameMath.lumaGrid(w, h, after)))
        assertTrue(FrameMath.spotDiffers(FrameMath.spot(w, h, before, 160, 180), FrameMath.spot(w, h, after, 160, 180)))
    }

    @Test fun anUntouchedSpotDoesNotDiffer() {
        assertFalse(FrameMath.spotDiffers(FrameMath.spot(w, h, frame(false), 40, 40), FrameMath.spot(w, h, frame(true), 40, 40)))
        assertFalse(FrameMath.spotDiffers(null, FrameMath.spot(w, h, frame(true), 160, 180)))
    }

    // The two samplings must be different from before the action and the same as each other: the ones that are always there after the hook is counted, and the ones that the cursor flashes are not counted.
    @Test fun settledNeedsBothSamplesChangedAndAlike() {
        val before = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        val on = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        val off = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        assertTrue(FrameMath.spotSettled(before, on, on))
        assertFalse(FrameMath.spotSettled(before, on, off))
        assertFalse(FrameMath.spotSettled(before, off, on))
        assertFalse(FrameMath.spotSettled(before, off, off))
        assertFalse(FrameMath.spotSettled(null, on, on))
    }
}
