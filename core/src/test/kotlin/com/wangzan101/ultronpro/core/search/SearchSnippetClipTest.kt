package com.wangzan101.ultronpro.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search summary is cut off to 600 code points, and half of the proxy pair cannot be left. */
class SearchSnippetClipTest {
    @Test fun blankUrlsAreDropped() {
        assertNull(SearchHttp.hit("t", "  ", "s"))
    }

    @Test fun longSnippetsAreClippedWithoutSplittingASurrogatePair() {
        // The first ASCII character puts the 600 on a high-altitude agent for emoji
        val text = SearchHttp.hit("t", "https://example.com", "x" + "😀".repeat(700))!!.snippet
        assertTrue(text.endsWith("…"))
        val body = text.removeSuffix("…")
        assertEquals(600, body.codePointCount(0, body.length))
        assertFalse("must not end with a lone high surrogate", body.last().isHighSurrogate())
        assertEquals("clipped snippet must be valid Unicode", body,
            String(body.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    @Test fun shortSnippetsAreOnlyTrimmed() {
        assertEquals("hello", SearchHttp.hit("t", "https://example.com", "  hello  ")!!.snippet)
        assertEquals("😀😀", SearchHttp.hit("t", "https://example.com", "😀😀")!!.snippet)
    }
}
