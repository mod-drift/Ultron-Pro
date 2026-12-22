package com.wangzan101.ultronpro.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationHoldTest {
    private class FakeSettings(vararg start: Pair<String, String?>) : GlobalSettingPort {
        val values = mutableMapOf(*start)
        var failWrites = false
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?): Boolean {
            if (failWrites) return false
            if (value == null) values.remove(key) else values[key] = value
            return true
        }
    }

    private val w = "window_animation_scale"
    private val t = "transition_animation_scale"
    private val a = "animator_duration_scale"

    /** The original values recorded when the animation was turned off in the old version: items are written back during restoration, items that have not been set are deleted, and records are cleared after restoration. */
    @Test fun restoreWritesOriginalsBack() {
        val s = FakeSettings(w to "0", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1.0", t to "0.5", a to null)) }
        val hold = AnimationHold(s, store)
        assertTrue(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.0", t to "0.5"), s.values)
        assertNull(store.load())
        assertFalse(hold.holding)
    }

    /** If there is no record, it is considered to have been restored, and the system settings will not be touched. */
    @Test fun noRecordIsLeftAlone() {
        val s = FakeSettings(w to "0", t to "0.0", a to "0")
        val hold = AnimationHold(s, MemoryMarker())
        assertFalse(hold.holding)
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "0", t to "0.0", a to "0"), s.values)
    }

    /** If you cannot write it back, leave it in the record and try again next time; the user cannot change it during this period. */
    @Test fun failedRestoreStaysForLaterAndUserChangesWin() {
        val s = FakeSettings(w to "1.5", t to "0", a to "0")
        val store = MemoryMarker().apply { save(mapOf(w to "1", t to "1", a to "1")) }
        val hold = AnimationHold(s, store)
        s.failWrites = true
        assertFalse(hold.restore())
        assertEquals(mapOf(t to "1", a to "1"), store.load())
        s.failWrites = false
        assertTrue(hold.restore())
        assertEquals(mapOf(w to "1.5", t to "1", a to "1"), s.values)
        assertNull(store.load())
    }
}
