package com.wangzan101.ultronpro.core.cap.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The whole page text is segmented by PageRead: each segment has at most maxChars UTF-16 units, and the cut point does not fall between a pair of proxies. */
class PageReadSegmentTest {
    private val emoji = "🎉"

    @Test fun aCutInsideAnEmojiLeavesTheWholeEmojiToTheNextSegment() {
        val page = "$emoji All-round"
        val first = PageRead(maxChars = 4, offset = 0).segment(page)
        assertEquals("Promotion ", first.text)
        assertTrue(first.truncated)
        assertEquals(3, first.nextOffset)
        val next = PageRead(maxChars = 4, offset = 3).segment(page)
        assertEquals("$emoji All", next.text)
        assertEquals(7, next.nextOffset)
        val last = PageRead(maxChars = 4, offset = 7).segment(page)
        assertEquals("Field", last.text)
        assertFalse(last.truncated)
        assertNull(last.nextOffset)
    }

    @Test fun aCutOutsideAnEmojiIsWhereItAlwaysWas() {
        val page = "$emoji All-round"
        val (text, next) = PageRead(maxChars = 5, offset = 0).segment(page)
        assertEquals("Promotion $emoji", text)
        assertEquals(5, next)
        val whole = PageRead(maxChars = 8, offset = 0).segment(page)
        assertEquals(page, whole.text)
        assertNull(whole.nextOffset)
        val tiny = PageRead(maxChars = 1, offset = 1).segment(page)
        assertEquals("Sales", tiny.text)
        assertEquals(2, tiny.nextOffset)
    }

    /** Only one unit is allowed in a paragraph. The next paragraph starts from emoji: if it is retreated, it will be empty. NextOffset will stop in place and will not retreat at this time. */
    @Test fun aOneUnitSegmentDoesNotGetStuckOnAnEmoji() {
        val seg = PageRead(maxChars = 1, offset = 3).segment("$emoji All-round")
        assertEquals(1, seg.text.length)
        assertEquals(4, seg.nextOffset)
    }

    @Test fun anOffsetPastTheEndGivesAnEmptyLastSegment() {
        val seg = PageRead(maxChars = 100, offset = 50).segment("$emoji All-round")
        assertEquals("", seg.text)
        assertFalse(seg.truncated)
        assertNull(seg.nextOffset)
    }

    @Test fun pagingThroughAnEmojiRichTextLosesNothingAndNeverSplitsACharacter() {
        val text = "The first paragraph 😀 in the middle ends of the $emoji$emoji.".repeat(3) + "🙂"
        for (max in 2..9) {
            val segments = mutableListOf<String>()
            var next: Int? = 0
            var reads = 0
            while (next != null) {
                val seg = PageRead(max, next).segment(text)
                segments += seg.text
                assertTrue("max=$max This section exceeds the ceiling", seg.text.length <= max)
                assertEquals("max = $max", seg.nextOffset != null, seg.truncated)
                next = seg.nextOffset
                assertTrue("max=$max cannot read", ++reads <= text.length)
            }
            segments.forEach { s ->
                assertFalse("max=$max End of section is a half-high agent", s.isNotEmpty() && s.last().isHighSurrogate())
                assertFalse("max = $max, first part is a half low agent", s.isNotEmpty() && s.first().isLowSurrogate())
            }
            assertEquals("max=$max", text, segments.joinToString(""))
        }
    }
}
