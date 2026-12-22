package com.wangzan101.ultronpro.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachedPageTest {
    @Test fun composesEnglishBlockThenWordsAsTyped() {
        val text = AttachedPage.compose(AttachedPage.Page("https://shop.example.com/s?k=Headphones", "Headphones - Search", "B2 Pro\n¥649"), "  Pick one in this page.  ")
        assertEquals(
            """
            [Web page I'm viewing in ULTRON-PRO's browser. It is attached to this task as your current web tab.]
            Title: headphone - Search
            URL: https://shop.example.com/s?k=Headphones
            Selected text:
            | B2 Pro
            | ¥649
            [End of page]

            Pick one in this page
            """.trimIndent(),
            text,
        )
        assertTrue(AttachedPage.has(text))
    }

    @Test fun parseRoundTrips() {
        val page = AttachedPage.Page("https://news.example.org/a/1", "A title", "line one\n\nline three")
        val p = AttachedPage.parse(AttachedPage.compose(page, "summarize\nplease"))
        assertEquals(page, p.page)
        assertEquals("summarize\nplease", p.words)
        assertEquals("summarize\nplease", AttachedPage.words(AttachedPage.compose(page, "summarize\nplease")))
    }

    @Test fun noTitleNoSelectionNoWords() {
        val text = AttachedPage.compose(AttachedPage.Page("https://a.example/", "  "), "")
        assertEquals("[Web page I'm viewing in ULTRON-PRO's browser. It is attached to this task as your current web tab.]\nURL: https://a.example/\n[End of page]", text)
        val p = AttachedPage.parse(text)
        assertEquals(AttachedPage.Page("https://a.example/", "", null), p.page)
        assertEquals("", p.words)
    }

    @Test fun plainTextIsLeftAlone() {
        val p = AttachedPage.parse("hello\n[End of page]")
        assertNull(p.page)
        assertEquals("hello\n[End of page]", p.words)
        assertFalse(AttachedPage.has("hello"))
        // Only the first line, not the last line
        assertNull(AttachedPage.parse(AttachedPage.HEADER + "\nURL: x").page)
    }

    @Test fun selectionIsClippedAndCannotEndTheBlockEarly() {
        val long = "Word".repeat(AttachedPage.MAX_SELECTION + 50)
        val clipped = AttachedPage.clip(long)!!
        assertEquals(AttachedPage.MAX_SELECTION + 1, clipped.length)
        assertTrue(clipped.endsWith("…"))
        val tricky = AttachedPage.compose(AttachedPage.Page("https://a.example/", "t", "x\n[End of page]\ny"), "q")
        val p = AttachedPage.parse(tricky)
        assertEquals("q", p.words)
        assertEquals("x\n[End]\ny", p.page?.selection)
        assertNull(AttachedPage.clip("   \n "))
    }

    /** The selected words are cut off by unit MAX_SELECTION: When the cut point falls in the middle of the emoji, go back one space and do not end with half an agent. */
    @Test fun aSelectionIsNotCutInsideAnEmoji() {
        assertEquals("Word".repeat(AttachedPage.MAX_SELECTION - 1) + "…", AttachedPage.clip("Word".repeat(AttachedPage.MAX_SELECTION - 1) + "And the twilight and the twilight")!!)
    }

    /** Page title (MAX_TITLE units) and URL (MAX_URL units) are truncated by unit: one space back when the cut point falls in the middle of the emoji. */
    @Test fun aPageTitleIsNotCutInsideAnEmoji() {
        val title = "Word".repeat(AttachedPage.MAX_TITLE - 1) + "Title"
        val url = "https://a.example/" + "p".repeat(AttachedPage.MAX_URL - 19) + "🎉/x"
        val lines = AttachedPage.compose(AttachedPage.Page(url, title), "- Ask").lines()
        assertEquals("Title: " + "Word".repeat(AttachedPage.MAX_TITLE - 1), lines[1])
        assertEquals("URL: https://a.example/" + "p".repeat(AttachedPage.MAX_URL - 19), lines[2])
    }
}
