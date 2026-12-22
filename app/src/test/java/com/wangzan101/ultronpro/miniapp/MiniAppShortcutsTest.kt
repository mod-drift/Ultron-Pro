package com.wangzan101.ultronpro.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The number of the desktop shortcut: the same mini-application is the same every time (the one is updated when it is released again, and can be deactivated according to the number if deleted), and different mini-applications do not conflict. */
class MiniAppShortcutsTest {
    @Test fun shortcutIdIsStable() {
        assertEquals("miniapp:ledger-3f9a", MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertNotEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9b"))
    }

    @Test fun eachMiniAppIsItsOwnRecentsDocument() {
        // System press data for "existing document jobs" (documentLaunchMode=intoExisting), without identifier:
        // When the data is all empty, opening the second mini-application will be merged into the first task and the first one will also be displayed. The data of each small application should be different and the same every time
        assertEquals("ultronpro-miniapp://app/ledger-3f9a", MiniAppActivity.documentData("ledger-3f9a"))
        assertEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("ledger-3f9a"))
        assertNotEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("price-9c12"))
    }

    @Test fun fallbackIconUsesTheFirstLetter() {
        // No first word for icon.png; empty name with "Small"
        assertEquals("Remember", MiniAppShortcuts.letter("Account book"))
        assertEquals("L", MiniAppShortcuts.letter(" ledger"))
        assertEquals("Small", MiniAppShortcuts.letter("  "))
        // The face is waiting for two chars to be unwritten
        assertEquals("📒", MiniAppShortcuts.letter("• Account books"))
    }

    @Test fun iconDecodeRejectsAbsurdSizesAndSamplesDown() {
        // I can't read the size, the grotesqueness of the edge
        assertNull(MiniAppShortcuts.sampleSize(0, 0))
        assertNull(MiniAppShortcuts.sampleSize(-1, 192))
        assertNull(MiniAppShortcuts.sampleSize(MiniAppShortcuts.MAX_ICON_SIDE + 1, 192))
        assertNull(MiniAppShortcuts.sampleSize(192, 50_000))
        // Normal size, smaller than target
        assertEquals(1, MiniAppShortcuts.sampleSize(192, 192))
        assertEquals(1, MiniAppShortcuts.sampleSize(64, 64))
        assertEquals(1, MiniAppShortcuts.sampleSize(383, 383))
        // Large to not less than the smallest of 192
        assertEquals(2, MiniAppShortcuts.sampleSize(384, 384))
        assertEquals(2, MiniAppShortcuts.sampleSize(512, 512))
        assertEquals(16, MiniAppShortcuts.sampleSize(4096, 4096))
        // Long: do not shrink by short edge, but the pixels are pressed to the upper limit
        val s = MiniAppShortcuts.sampleSize(4096, 300)!!
        assertTrue((4096L / s) * (300 / s) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        // No size within the boundary can be removed beyond the limit
        for (w in listOf(1, 191, 192, 1000, 2049, 4096)) for (h in listOf(1, 192, 777, 4096)) {
            val k = MiniAppShortcuts.sampleSize(w, h)!!
            assertTrue("$w x $h / $k", (w / k).toLong() * (h / k) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        }
    }
}
