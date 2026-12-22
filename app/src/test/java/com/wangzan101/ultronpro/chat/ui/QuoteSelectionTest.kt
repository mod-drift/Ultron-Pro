package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Selection slicing: Cut out text from the selected range; if empty (no range, overlapping ranges, all cut out is blank), return null. */
class QuoteSelectionTest {
    @Test fun slicesTheSelectedText() {
        assertEquals("bc", sliceSelection("abcde", TextRange(1, 3)))
        assertEquals("abcde", sliceSelection("abcde", TextRange(0, 5)))
        assertEquals("x", sliceSelection("  x  ", TextRange(0, 5)))
    }

    @Test fun blankOrCollapsedSelectionIsNull() {
        assertNull(sliceSelection("abc", null))
        assertNull(sliceSelection("abc", TextRange(2, 2)))
        assertNull(sliceSelection("abc", TextRange(1, 1)))
        assertNull(sliceSelection("   ", TextRange(0, 3)))
    }

    @Test fun multipleSelectedBlocksJoinInReadingOrder() {
        val parts = listOf(
            Offset(0f, 30f) to "Second paragraph",
            Offset(0f, 10f) to "First paragraph",
            Offset(20f, 10f) to "The back of the peer",
        )
        assertEquals("First, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second, the second", readingOrderText(parts))
        assertEquals("Just one", readingOrderText(listOf(Offset.Zero to "Just one")))
        assertNull(readingOrderText(emptyList()))
    }
}
