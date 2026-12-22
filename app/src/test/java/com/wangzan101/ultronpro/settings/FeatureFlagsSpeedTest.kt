package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsSpeedTest {
    private val promoted = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)

    @Test fun freshInstallTurnsOnPromotedSpeedups() {
        assertEquals(promoted, FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs()).speedFlags())
    }

    @Test fun promotedSpeedupsTurnBackOnOnceAndDeepLinksStayAsTheyWere() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        // I have done this in previous version upgrades. In the debug version, I turned off continuous operation and playback, and turned it on to open the page directly: when converting to full version, all six items are turned on, but opening the page directly remains the same.
        prefs.edit().putString("speed_flags", "deepLinks,inlineScreen")
            .putBoolean("speed_defaults_applied_v2", true).putBoolean("speed_defaults_applied_v3", true)
            .putBoolean("speed_defaults_applied_v4", true).putBoolean("speed_defaults_applied_v5", true).commit()
        val flags = FeatureFlags(prefs)
        assertEquals(promoted.copy(deepLinks = true), flags.speedFlags())
        // Afterwards, the evaluation temporarily closes an item. When it is read back, it will be closed and will not be opened again.
        flags.setSpeed(flags.speedFlags().copy(replay = false))
        assertFalse(FeatureFlags(prefs).speedFlags().replay)
        assertTrue(FeatureFlags(prefs).speedFlags().batchSteps)
    }
}
