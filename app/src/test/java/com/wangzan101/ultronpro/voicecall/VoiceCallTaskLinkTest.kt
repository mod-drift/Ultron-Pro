package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.core.agent.Turn as ChatTurn
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCallTaskLinkTest {
    private val saved = listOf(
        ChatTurn("Open Settings", "It's on", "succeeded", runId = "run-1"),
        ChatTurn("And look at Bluetooth", "Yes", "succeeded", runId = "run-2"),
        ChatTurn("Thank you", "", "desk"),
    )

    @Test fun `The one that opened and ran.`() {
        assertEquals("run-3", VoiceCallTaskLink.runFor(DeskTaskPhase.Running, "run-3") { saved })
        assertEquals("run-3", VoiceCallTaskLink.runFor(DeskTaskPhase.NeedsYou, "run-3") { saved })
    }

    @Test fun `I'm not gonna take the last one when I'm running.`() {
        assertNull(VoiceCallTaskLink.runFor(DeskTaskPhase.Running, null) { saved })
    }

    @Test fun `The line is still running.,Back Session`() {
        assertNull(VoiceCallTaskLink.runFor(DeskTaskPhase.Queued, "run-3") { saved })
    }

    @Test fun `Last run in open session after finished`() {
        assertEquals("run-2", VoiceCallTaskLink.runFor(DeskTaskPhase.Done, null) { saved })
        assertEquals("run-2", VoiceCallTaskLink.runFor(DeskTaskPhase.Failed, null) { saved })
        assertEquals("run-3", VoiceCallTaskLink.runFor(DeskTaskPhase.Cancelled, "run-3") { error("The one that ran was still there. No need to read the store") })
        assertNull(VoiceCallTaskLink.runFor(DeskTaskPhase.Done, null) { emptyList() })
    }
}
