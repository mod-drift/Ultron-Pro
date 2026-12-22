package com.wangzan101.ultronpro.miniapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The original entry, "Page just clicked": about 2 is valid in seconds, and clicks on one pie job. */
class PageTouchTest {
    private var now = 10_000L
    private val touch = PageTouch { now }

    @Test fun neverTouchedIsNoTouch() {
        assertFalse(touch.takeTouch())
    }

    @Test fun freshTouchCountsOnce() {
        touch.touched()
        now += 1_500
        assertTrue(touch.takeTouch())
        // You can't do the same thing
        assertFalse(touch.takeTouch())
    }

    @Test fun staleTouchDoesNotCount() {
        touch.touched()
        now += PageTouch.WINDOW_MS + 1
        assertFalse(touch.takeTouch())
        // I took the expired ones, too. I'll count them again
        touch.touched()
        assertTrue(touch.takeTouch())
    }

    @Test fun latestTouchWins() {
        touch.touched()
        now += 5_000
        touch.touched()
        now += 100
        assertTrue(touch.takeTouch())
    }
}
