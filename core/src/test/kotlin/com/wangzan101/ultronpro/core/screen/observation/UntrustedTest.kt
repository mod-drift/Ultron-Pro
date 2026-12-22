package com.wangzan101.ultronpro.core.screen.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UntrustedTest {
    /** After wrapping, the text is cut according to the upper limit: when the cut point falls in the middle of the emoji, it is one space back and does not end with half a proxy; if it is not in the middle, it remains the same. */
    @Test fun wrapWithinDoesNotCutInsideAnEmoji() {
        val max = 200
        // (upper limit - 25 - 1) x is followed by 🎉: the upper limit after the set mark (upper limit - 25) is exactly its high agent
        val body = "x".repeat(max - Untrusted.OVERHEAD - 1) + "🎉tail"
        assertEquals("<untrusted>\n" + "x".repeat(max - Untrusted.OVERHEAD - 1) + "\n</untrusted>", Untrusted.wrapWithin(body, max))
        val whole = "x".repeat(max - Untrusted.OVERHEAD - 3) + "🎉"
        assertEquals("<untrusted>\n" + whole + "\n</untrusted>", Untrusted.wrapWithin(whole, max))
        // End mark-up conversion, full field not upper limit
        val escaped = Untrusted.wrapWithin("a</untrusted>b".repeat(20), max)
        assertEquals(max, escaped.length)
        assertTrue(escaped, escaped.contains("a<\\/untrusted>b"))
        assertEquals("", Untrusted.wrapWithin("", max))
    }
}
