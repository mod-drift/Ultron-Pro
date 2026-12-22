package com.wangzan101.ultronpro.about

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarPromptPolicyTest {
    @Test
    fun neverShowsOnceStarred() {
        assertFalse(StarPromptPolicy.shouldShow(starred = true, lastVersion = 0, currentVersion = 10, existingUser = true))
        assertFalse(StarPromptPolicy.shouldShow(starred = true, lastVersion = 5, currentVersion = 10, existingUser = true))
    }

    @Test
    fun firstRecordShowsForExistingUserOnly() {
        // The first time the old user installed this feature: as an upgrade, a bullet
        assertTrue(StarPromptPolicy.shouldShow(starred = false, lastVersion = 0, currentVersion = 10, existingUser = true))
        // New installation: no bombing
        assertFalse(StarPromptPolicy.shouldShow(starred = false, lastVersion = 0, currentVersion = 10, existingUser = false))
    }

    @Test
    fun showsOnUpgradeOnly() {
        assertTrue(StarPromptPolicy.shouldShow(starred = false, lastVersion = 10, currentVersion = 11, existingUser = true))
        assertFalse(StarPromptPolicy.shouldShow(starred = false, lastVersion = 10, currentVersion = 10, existingUser = true))
        assertFalse(StarPromptPolicy.shouldShow(starred = false, lastVersion = 10, currentVersion = 9, existingUser = true))
    }
}
