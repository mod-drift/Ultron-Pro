package com.wangzan101.ultronpro.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerNavTest {
    private val keys = listOf("connect", "channels", "saved", "plans", "files", "browser", "mini", "calls", "teach")

    @Test
    fun firstOpenUsesDefaultOrder() {
        assertEquals(DefaultNavOrder, normalizeNavOrder(null, keys))
    }

    /** The functions that are not known in the order that is stored are lost; the new ones are later added to the last, that is, in "more". */
    @Test
    fun savedOrderDropsUnknownAndAppendsNew() {
        val saved = listOf("connect", "calls", "gone", NAV_DIVIDER, "saved")
        assertEquals(
            listOf("connect", "calls", NAV_DIVIDER, "saved", "channels", "plans", "files", "browser", "mini", "teach"),
            normalizeNavOrder(saved, keys),
        )
    }

    /** People who have saved the order before: let AI use ULTRON-PRO, message channel, and browser to move to the top once, and the rest will be arranged as he did. */
    @Test
    fun earlierSavedOrderGetsTheNewOnesOnTopOnce() {
        val before = listOf("saved", "plans", "files", NAV_DIVIDER, "browser", "mini", "calls", "teach")
        val raised = normalizeNavOrder(before, keys)
        assertEquals(listOf("connect", "channels", "browser", "saved", "plans", "files", NAV_DIVIDER, "mini", "calls", "teach"), raised)
        // Then he drags them into "more" and then he takes them
        val moved = unpinNav(unpinNav(raised, "connect"), "channels")
        assertEquals(moved, normalizeNavOrder(moved, keys))
        assertEquals(listOf("browser", "saved", "plans", "files", NAV_DIVIDER, "channels", "connect", "mini", "calls", "teach"), moved)
    }

    /** Drag: Move to whichever position you want, and put or take out the sidebar when you cross the dividing line. */
    @Test
    fun movingAcrossDividerPinsAndUnpins() {
        val order = DefaultNavOrder
        val pinned = moveNav(order, "calls", 1)
        assertEquals(listOf("connect", "calls", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "teach"), pinned)
        val unpinned = moveNav(order, "saved", order.size - 1)
        assertEquals(listOf("connect", "channels", "browser", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach", "saved"), unpinned)
    }

    /** Accessibility: The last column in the sidebar, the first in the "More" column. */
    @Test
    fun pinAndUnpinLandNextToDivider() {
        assertEquals(listOf("connect", "channels", "browser", "saved", "plans", "teach", NAV_DIVIDER, "files", "mini", "calls"), pinNav(DefaultNavOrder, "teach"))
        assertEquals(listOf("connect", "channels", "browser", "plans", NAV_DIVIDER, "saved", "files", "mini", "calls", "teach"), unpinNav(DefaultNavOrder, "saved"))
    }
}
