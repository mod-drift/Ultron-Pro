package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.core.learn.teach.TeachPhase
import com.wangzan101.ultronpro.core.learn.teach.TeachSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.teach.ui.showDone

class TeachEntryTest {
    private fun saved(goal: String) = TeachSession(id = "s1", goal = goal, phase = TeachPhase.Saved)

    /** The first one is to ask the new target, not to stop on the last "learning" page. */
    @Test fun aNewGoalBringsBackTheIntroInsteadOfTheOldDonePage() {
        assertFalse(showDone(saved("Searching for the renovation of Little Red Books"), "Find a charger on the map"))
    }

    @Test fun enteringWithoutANewGoalStaysOnTheDonePage() {
        assertTrue(showDone(saved("Searching for the renovation of Little Red Books"), null))
        assertTrue(showDone(saved("Searching for the renovation of Little Red Books"), ""))
        assertTrue(showDone(saved("Searching for the renovation of Little Red Books"), "Searching for the renovation of Little Red Books"))
    }

    @Test fun onlyTheSavedPageIsDone() {
        assertFalse(showDone(saved("Objective").copy(phase = TeachPhase.Recording), "Other targets"))
        assertFalse(showDone(null, "Other targets"))
    }
}
