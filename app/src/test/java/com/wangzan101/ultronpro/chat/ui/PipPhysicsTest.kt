package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.chat.ui.PipPhysics.Corner
import org.junit.Assert.assertEquals
import org.junit.Test

class PipPhysicsTest {
    // 1080×2400 screen: the top bar occupies 300 (including the status bar), the input bar occupies 250 (including the navigation bar), and the system bar occupies 60 and 40
    private val collapsedTop = 300f
    private val collapsedBottom = 250f
    private val safeTop = 60f
    private val safeBottom = 40f

    @Test fun collapsedPipKeepsClearOfTheTopBarAndComposer() {
        assertEquals(collapsedTop to collapsedBottom, insets(1f))
    }

    @Test fun expandedPipOnlyAvoidsTheSystemBars() {
        assertEquals(safeTop to safeBottom, insets(0f))
    }

    @Test fun insetsSlideBetweenTheTwoStates() {
        val (top, bottom) = insets(0.5f)
        assertEquals(180f, top, 0.01f)
        assertEquals(145f, bottom, 0.01f)
        // The rate of over-reach is caught
        assertEquals(collapsedTop to collapsedBottom, insets(3f))
        assertEquals(safeTop to safeBottom, insets(-1f))
    }

    @Test fun expandedPipReachesTheScreenEdges() {
        val pipWidth = 220f
        val pipHeight = 470f
        val margin = 30f
        val collapsed = PipPhysics.Bounds(1080f, 2400f, pipWidth, pipHeight, margin, collapsedTop, collapsedBottom)
        val expanded = PipPhysics.Bounds(1080f, 2400f, pipWidth, pipHeight, margin, safeTop, safeBottom)
        // Upside status bar and bottom navigation bar when expanding: whole screen can stop, not just in the middle
        assertEquals(30f to 90f, expanded.position(Corner.TopStart))
        assertEquals(830f to 1860f, expanded.position(Corner.BottomEnd))
        // At the time of closing, it was still under the top bar, above the input bar
        assertEquals(30f to 330f, collapsed.position(Corner.TopStart))
        assertEquals(830f to 1650f, collapsed.position(Corner.BottomEnd))
    }

    private fun insets(share: Float): Pair<Float, Float> =
        PipPhysics.restingInsets(collapsedTop, collapsedBottom, safeTop, safeBottom, share)
}
