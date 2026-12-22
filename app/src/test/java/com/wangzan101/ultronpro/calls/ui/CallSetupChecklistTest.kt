package com.wangzan101.ultronpro.calls.ui

import com.wangzan101.ultronpro.calls.CallConfig
import com.wangzan101.ultronpro.calls.CallMsg
import com.wangzan101.ultronpro.calls.CallRuntimeState
import com.wangzan101.ultronpro.i18n.ResFileTexts
import com.wangzan101.ultronpro.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CallSetupChecklistTest {
    private fun <T> withTexts(folder: String, tag: String, block: () -> T): T {
        val previous = UiText.source
        UiText.source = ResFileTexts(folder, Locale.forLanguageTag(tag))
        try { return block() } finally { UiText.source = previous }
    }

    /** The reason why the background standby is blocked must be displayed according to the current interface language through CallText.display(), and the original Chinese text cannot be spelled out by toString(). */
    @Test fun standbyBlockedReasonUsesCurrentUiLanguage() {
        val lockNote = "Lock screen note."
        val state = CallRuntimeState(backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS())

        withTexts("values", "en") {
            assertEquals(
                "Allow background standby notifications\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
        withTexts("values-ja", "ja") {
            assertEquals(
                "Please allow background waiting notifications\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
        withTexts("values-zh", "zh") {
            assertEquals(
                "Waiting notice for waiting time\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
    }

    @Test fun standbyBlockedReasonIsHiddenWhileStartingOrAbsent() {
        val lockNote = "Lock screen note."
        val starting = CallRuntimeState(
            backgroundStandbyStarting = true,
            backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS(),
        )
        withTexts("values", "en") {
            assertEquals(lockNote, callBackgroundStandbyNote(starting, lockNote))
            assertEquals(lockNote, callBackgroundStandbyNote(CallRuntimeState(), lockNote))
        }
    }

    /** Mobile phone call audio is usually not a step; after the first call, the sound was abnormal, so this extra step was taken. */
    @Test fun audioStepOnlyAfterAFailedSoundCheck() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.None, CallBatteryPolicy.values().first())
        val state = CallRuntimeState(prepared = true, shellConnected = true)
        val ok = CallConfig(enabled = true)
        assertEquals(emptyList<CallSetupStep>(), callSetupMissing(ok, state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
        assertEquals(listOf(CallSetupStep.Audio),
            callSetupMissing(ok.copy(audioCheckFailed = true), state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
    }
}
