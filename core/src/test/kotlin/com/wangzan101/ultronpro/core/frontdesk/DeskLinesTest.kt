package com.wangzan101.ultronpro.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskLinesTest {
    // Progress is the original message of the mission: the App name and title in the quotes are all important
    @Test
    fun quotedDetailsAreKept() {
        assertEquals("Open the soda music and look for the Associates entrance", stripDetails("Open the soda music and look for the Associates entrance"))
        assertEquals("Opened the event 'Dinner with Sam'", stripDetails("Opened the event 'Dinner with Sam'"))
    }

    // The coordinates are for the machine. Remove them; the blank harvest is a line
    @Test
    fun coordinatesAreStrippedAndWhitespaceCollapsed() {
        assertEquals("It's Friday dinner", stripDetails("\n has opened Friday dinner"))
    }

    // No truncation of characters
    @Test
    fun longLinesAreNotCut() {
        val long = "The first time I saw a car on the bridge between Beijing and Shanghai, I saw a car on the first day of the month".repeat(10)
        assertEquals(long.trim(), deskLine(long))
        assertNull(deskLine("  [1, 2] "))
    }
}
