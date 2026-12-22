package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SeatWaitCopyTest {
    @get:Rule val texts = ChineseTexts()

    @Test
    fun seatWaitCopyNamesHolder() {
        val copy = seatWaitCopy("Buying food")
        assertTrue(copy, copy.contains("Buying food"))
        assertEquals(tr(R.string.task_waiting_seat, "Buying food"), copy)
    }

    @Test
    fun seatWaitCopyFallsBackWithoutTitle() {
        val other = tr(R.string.task_waiting_seat_other)
        assertEquals(other, seatWaitCopy(null))
        assertEquals(other, seatWaitCopy("  "))
    }

    @Test
    fun jumpTargetPrefersRef() {
        assertEquals("holder", TaskState.Held(GateReason.waitingSeat("When the \"Buy the food\" is over,", "holder")).jumpTarget("own"))
        assertEquals("own", TaskState.Held(GateReason.waitingSeat("Wait till another mission runs out of cell phones", null)).jumpTarget("own"))
        assertEquals("own", TaskState.Running(step = 1, note = "").jumpTarget("own"))
    }
}
