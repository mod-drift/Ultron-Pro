package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteSlotsTest {
    private fun route(template: String, slots: Int) = Route("r", template, slots, emptyList(), emptyMap(), emptyList(), lastUsedMs = 0)

    @Test fun bindsExactOriginalTextAndOutOfOrderSlotNumbers() {
        assertEquals(listOf("hello world", "Zhang Sanfeng"),
            RouteSlots.extract(route("Sending message to {2}", 2), "Here, Sanfeng. Send a message to hello.world"))
        assertEquals(emptyList<String>(), RouteSlots.extract(route("Open Settings", 0), "Open Settings"))
    }

    @Test fun preservesLeadingAndTrailingWhitespaceInsideOriginalParameterSpans() {
        val content = "    indented\n"
        assertEquals(listOf(content), RouteSlots.extract(route("Write the following to the memo:", 1),
            "Please copy the contents below: $content"))
        assertEquals(listOf("\n  hello world\n", "Zhang San"), RouteSlots.extract(route("Send \"1\" to {2}", 2),
            "Send \"\n 1KT 2KTK\n\" to Chang San"))
        assertEquals(listOf("  hello  "), RouteSlots.extract(route("Write {1} and save it", 1), "Write hello and save it"))
    }

    @Test fun changedWhitespaceInFixedSegmentsFallsBackInsteadOfGuessingBoundaries() {
        assertNull(RouteSlots.extract(route("In the memo, it says:", 1), "Write it in the memo"))
        assertNull(RouteSlots.extract(route("Write {1} and then save", 1), "Write and save"))
        assertNull(RouteSlots.extract(route("Write", 2), "Writing other"))
    }

    @Test fun ambiguousBoundariesAndRepeatedValuesAreNotGuessed() {
        assertNull(RouteSlots.extract(route("Sending message to KK0KT", 2), "Send a message to Chang San and a message to Lee"))
        assertNull(RouteSlots.extract(route("Sending message to KK0KT", 2), "Send a good message"))
        assertNull(RouteSlots.extract(route("Write", 2), "Write \"E\""))
        assertNull(RouteSlots.extract(route("Write 1, then 1", 1), "Write a nail and then a nail"))
    }

    @Test fun rejectsMissingBoundariesExtraInstructionsAndExcessiveSearch() {
        assertNull(RouteSlots.extract(route("Open Settings", 0), "Open settings and close bluetooth"))
        assertNull(RouteSlots.extract(route("Write {1} and save it", 1), "Write and save and delete"))
        assertNull(RouteSlots.extract(route("Write", 1), "Write"))
        assertNull(RouteSlots.extract(route("Write", 1), "Write" + "a".repeat(8_001)))
        assertNull(RouteSlots.extract(route("Write {1} and then {2} Save", 2), "Write" + "And then..".repeat(200)))
    }

    /** The original words or templates are marked with small application page values: all are compared with the original words, and both directions match. */
    @Test fun pageValueMarksDoNotBreakMatching() {
        val typed = route("Search 1", 1)
        val asked = "Search" + PageValues.mark("Bananas")
        assertEquals(listOf("Bananas"), RouteSlots.extract(typed, asked))
        assertEquals(RouteChoice(typed, listOf("Bananas")), RouteMatcher.validated(typed, listOf("Bananas"), asked))
        // Templates previously written in original language with tags
        val old = route("Search" + PageValues.OPEN + "{1}" + PageValues.CLOSE, 1)
        assertEquals(listOf("Apple"), RouteSlots.extract(old, "Search the apples"))
        assertEquals(RouteChoice(old, listOf("Apple")), RouteMatcher.validated(old, listOf("Apple"), "Search the apples"))
    }
}
