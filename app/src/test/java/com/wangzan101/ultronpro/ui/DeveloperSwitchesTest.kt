package com.wangzan101.ultronpro.ui

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.settings.ui.DeveloperSwitches

class DeveloperSwitchesTest {
    @get:Rule val texts = ChineseTexts()

    /** There is no longer a switch for the speed increase that has been converted to a regular version. The experimental group only has the undecided ones to directly open the page. */
    @Test
    fun onlyUnsettledSwitchesRemain() {
        assertEquals(listOf("deep-links"), DeveloperSwitches.experimental(SpeedFlags.OFF).map { it.id })
    }

    /** The toggle switch only changes its own item, and the positive items keep their original values. */
    @Test
    fun toggleChangesOnlyItsOwnFlag() {
        val base = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)
        val sw = DeveloperSwitches.experimental(base).single()
        assertFalse(sw.checked)
        assertEquals(base.copy(deepLinks = true), sw.change(true))
        assertTrue(DeveloperSwitches.experimental(base.copy(deepLinks = true)).single().checked)
    }
}
