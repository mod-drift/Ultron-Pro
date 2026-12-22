package com.wangzan101.ultronpro.cap.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The temporary hiding of the host is then added to the apparent hidden of the owner of the window: the restoration only removes the temporary hiding and does not cover the changes made by the owner during the hiding period. */
class OverlayConcealTest {
    private fun window(): Pair<OverlayShow, MutableList<Boolean>> {
        val frames = mutableListOf<Boolean>()
        return OverlayShow { frames += it } to frames
    }

    @Test fun concealHidesEveryWindowAndRestoreShowsThemAgain() {
        val (a, _) = window()
        val (b, _) = window()
        val conceal = OverlayConceal(listOf(a, b))
        assertFalse(a.visible)
        assertFalse(b.visible)
        conceal.restore()
        assertTrue(a.visible)
        assertTrue(b.visible)
    }

    @Test fun ownerChangesWhileConcealedSurviveTheRestore() {
        val (progress, _) = window()
        val (panel, _) = window()
        panel.want(false)
        val conceal = OverlayConceal(listOf(progress, panel))
        // Hiding period: End of mission, host hides progress bars; the owner of the other window wants it to show
        progress.want(false)
        panel.want(true)
        assertFalse(progress.visible)
        assertFalse(panel.visible)
        conceal.restore()
        assertFalse(progress.visible)
        assertTrue(panel.visible)
    }

    @Test fun ownerHiddenWindowStaysHiddenAndRestoreOnlyCountsOnce() {
        val (w, frames) = window()
        w.want(false)
        val conceal = OverlayConceal(listOf(w))
        conceal.restore()
        assertFalse(w.visible)
        val c2 = OverlayConceal(listOf(w))
        w.want(true)
        conceal.restore()
        assertFalse(w.visible)
        c2.restore()
        assertTrue(w.visible)
        assertEquals(true, frames.last())
    }
}
