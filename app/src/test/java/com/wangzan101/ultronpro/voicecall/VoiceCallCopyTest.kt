package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.core.frontdesk.DeskEvent
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.i18n.ChineseTexts
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Error/end/status copy mapping of the call page: 8+1 type errors, one for each of the five end reasons; Ended(Background) of RESUMED timeout also has an independent statement. */
class VoiceCallCopyTest {

    @get:Rule val texts = ChineseTexts()

    @Test
    fun `Each type of error is one article`() {
        assertEquals("We don't have a real-time voice file. Check the configuration", voiceCallErrorText(VoiceCallError.Auth))
        assertEquals("Connect timed out. Try again", voiceCallErrorText(VoiceCallError.ConnectTimeout))
        assertEquals("The connection is broken", voiceCallErrorText(VoiceCallError.Disconnected))
        assertEquals("It's too secret. Try it later", voiceCallErrorText(VoiceCallError.RateLimited))
        assertEquals("There's been a real-time voice service error", voiceCallErrorText(VoiceCallError.Provider))
        assertEquals("The microphone won't get a sound", voiceCallErrorText(VoiceCallError.MicSilent))
        assertEquals("Sound channels are being occupied by other applications", voiceCallErrorText(VoiceCallError.AudioFocus))
        assertEquals("Wrong play", voiceCallErrorText(VoiceCallError.Playback))
        assertEquals("I'm on the phone. Try it after", voiceCallErrorText(VoiceCallError.Busy))
        assertEquals(VoiceCallError.entries.size, VoiceCallError.entries.map(::voiceCallErrorText).distinct().size)
    }

    @Test
    fun `Each cause of closure is one article`() {
        assertEquals("The call is over", voiceCallEndText(EndReason.Hangup))
        assertEquals("Hanged from the notice", voiceCallEndText(EndReason.Notification))
        assertEquals("We have a call coming in. Over", voiceCallEndText(EndReason.IncomingCall))
        assertEquals("5, no movement in minutes", voiceCallEndText(EndReason.Idle, idleMinutes = 5))
        assertEquals("5, no movement in minutes", voiceCallStatusText(VoiceCallState.Ended(EndReason.Idle, idleMinutes = 5)))
        assertEquals("Please go back to ULTRON-PRO and continue", voiceCallEndText(EndReason.Background))
        assertEquals(EndReason.entries.size, EndReason.entries.map { voiceCallEndText(it, 5) }.distinct().size)
    }

    @Test
    fun `Ongoing status words`() {
        assertEquals("Connecting..", voiceCallStatusText(VoiceCallState.Connecting))
        assertEquals("Checking the microphone..", voiceCallStatusText(VoiceCallState.MicCheck))
        assertEquals("Connected", voiceCallStatusText(VoiceCallState.Active(1_000L)))
        // The final state word is ending the / error
        assertEquals("The call is over", voiceCallStatusText(VoiceCallState.Ended(EndReason.Hangup)))
        assertEquals("Connect timed out. Try again", voiceCallStatusText(VoiceCallState.Failed(VoiceCallError.ConnectTimeout, 1)))
    }

    @Test
    fun `The front desk report says one word.,The text is blocked to the limit.`() {
        assertEquals("The one that was booked, it's done: two at 7:00", deskReportSpeech(DeskReport(DeskEvent.Succeeded("t1", "Two at 7:00"), "Booking the papers")))
        assertEquals("The one that ordered the dailies, asking you: What time is it?", deskReportSpeech(DeskReport(DeskEvent.NeedsAnswer("t1", "What time is it?", null), "Booking the papers")))
        // Only the lines are cut by protocol; neither chat nor front desk
        val long = deskReportSpeech(DeskReport(DeskEvent.Succeeded("t1", "Word".repeat(5_000)), "Booking the papers"))
        assertTrue(long.length <= "The one that was ordered".length + 1_800)
    }

    @Test
    fun `The typographical list returns to the local area.`() {
        fun result(status: String) = buildJsonObject { put("status", status) }
        assertEquals("Processing", typedDeskResult(result("started")))
        assertEquals("Processing", typedDeskResult(result("queued")))
        assertEquals("Processing", typedDeskResult(result("already_dispatched")))
        assertEquals("It didn't work out", typedDeskResult(result("failed")))
        assertEquals("It didn't work out", typedDeskResult(result("rejected")))
    }
}
