package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnlockFailureLineTest {
    @get:Rule val texts = ChineseTexts()

    /** The original sentence was suspended: where to re-store the certificate; all sources point to the same "cell phone operation". */
    @Test
    fun pausedAppendsHowToResume() {
        val base = tr(R.string.device_local_unlock_failed)
        assertEquals(base + " " + tr(R.string.device_local_unlock_paused), unlockFailureLine(paused = true))
    }

    /** Keep the original sentence when there is no pause (the placeholder is lost or cleared), so as not to mislead the user to re-save the credentials. */
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(tr(R.string.device_local_unlock_failed), unlockFailureLine(paused = false))
    }
}
