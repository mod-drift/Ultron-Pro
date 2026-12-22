package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

/** The maximum AI call duration is determined by ULTRON-PRO and is not released: no matter what has been saved before, it will be read out as the default 600 seconds. */
class CallSettingsDurationTest {
    @Test fun durationIsAlwaysTheDefault() {
        for (stored in listOf(0, 5, 120, 9_999)) {
            val prefs = MemoryPrefs()
            prefs.edit().putInt("max_seconds", stored).commit()
            assertEquals(CallPolicy.DEFAULT_SECONDS, CallSettings(prefs).state.value.maxCallSeconds)
        }
    }

    /** If the sound check says it is abnormal, write it down and change the connection method to clear it; the same thing happens when you read it again. */
    @Test fun audioCheckFailureSurvivesReloadUntilCleared() {
        val prefs = MemoryPrefs()
        val settings = CallSettings(prefs)
        settings.save(settings.state.value.copy(audioCheckFailed = true))
        assertEquals(true, CallSettings(prefs).state.value.audioCheckFailed)
        settings.save(settings.state.value.copy(audioMode = CallAudioMode.REDIRECT, audioCheckFailed = false))
        assertEquals(false, CallSettings(prefs).state.value.audioCheckFailed)
    }
}
