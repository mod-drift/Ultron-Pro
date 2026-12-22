package com.wangzan101.ultronpro.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several steps to delete small applications: first remove the plan, if you can’t remove it, don’t delete it entirely; if you can’t remove the capsule, just write it down and delete it anyway. */
class MiniAppDeleteTest {
    @Test fun stepsRunInOrder() {
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "capsule", "store"), done)
        assertNull(err)
    }

    @Test fun feedsThatCannotBeRemovedStopTheDelete() {
        // If the plan doesn't remove the memory, the plan runs once and for all with the "none" application: the whole thing is not deleted, it's thrown out
        val done = mutableListOf<String>()
        val thrown = runCatching {
            MiniApps.deleteSteps({ error("triggers file locked") }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        }.exceptionOrNull()
        assertEquals("triggers file locked", thrown?.message)
        assertEquals(emptyList<String>(), done)
    }

    @Test fun capsuleFailureStillDeletes() {
        // The capsule was opened with a "none" button: it couldn't be removed, and it was returned to the log
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { error("prefs") }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "store"), done)
        assertTrue(err is IllegalStateException)
    }
}
