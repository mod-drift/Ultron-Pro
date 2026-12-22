package com.wangzan101.ultronpro.core.screen.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ScreenNodeTest {
    @Test fun screenIdIsDeterministicAndStable() {
        val a = ScreenId.of("com.example.app", "About the local settings")
        val b = ScreenId.of("com.example.app", "About the local settings")
        assertEquals(a, b) // Same as twice entered
        assertEquals(16, a.length) // 16 hex
        assertNotEquals(ScreenId.of("com.example.app", "About the local settings"), ScreenId.of("com.other.app", "About the local settings")) // Different app
        assertNotEquals(ScreenId.of("com.example.app", "About the local settings"), ScreenId.of("com.example.app", "More about the local setting")) // Different Signature
        assertEquals(a, ScreenId.of("com.example.app", "About the local settings")) // Steady, no change over time
    }

    @Test fun transitionKeyUsesTupleNotCounters() {
        val a = Transition("click", "Settings", TransitionEffect.NAVIGATED, "target", count = 1, offTrack = 0)
        val b = Transition("click", "Settings", TransitionEffect.NAVIGATED, "target", count = 9, offTrack = 3)
        assertEquals(a.key(), b.key()) // Same (action, target, effect, screen) is a side, with / running different times
        val c = Transition("click", "Back", TransitionEffect.NAVIGATED, "target", count = 1)
        assertNotEquals(a.key(), c.key()) // Different targets, different sides
    }
}
