package com.wangzan101.ultronpro.device

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The main screen does not shine on itself; it returns "a display of any kind of awakeness" only if it is not read. */
class MainScreenTest {
    @Test fun mainDisplayOffWinsOverAnotherAwakeGroup() {
        // The virtual screen / side screen was awake: isInteractive was true, the main screen was actually extinguished (with a utensils screen display)
        for (state in listOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)) {
            assertFalse("state $state", MainScreen.isOn(state) { true })
        }
    }

    @Test fun mainDisplayOnStatesCountAsOn() {
        for (state in listOf(Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND)) {
            assertTrue("state $state", MainScreen.isOn(state) { false })
        }
    }

    @Test fun unreadableStateFallsBackToInteractive() {
        for (state in listOf(null, Display.STATE_UNKNOWN)) {
            assertTrue(MainScreen.isOn(state) { true })
            assertFalse(MainScreen.isOn(state) { false })
        }
    }

    @Test fun interactiveIsOnlyReadWhenNeeded() {
        var reads = 0
        MainScreen.isOn(Display.STATE_ON) { reads++; false }
        MainScreen.isOn(Display.STATE_OFF) { reads++; true }
        assertEquals(0, reads)
    }
}
