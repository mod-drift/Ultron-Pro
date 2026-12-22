package com.wangzan101.ultronpro.calls

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFarewellPlaybackTest {
    @Test fun naturalClosingCanFinishWithoutACallerFarewellButOnlyAfterPlayback() {
        val turn = CallFarewellPlayback()
        turn.afterPairedFlush()
        turn.callerFinal("We've got a clear time and address. Okay", complete = true)
        turn.assistantFinal("Wednesday at 2:00, I'll write it down. That's it.")
        assertNull(turn.takeFence())
        turn.audioStarted()
        turn.audio(4_800)
        turn.audioEnded()
        val fence = checkNotNull(turn.takeFence())
        assertFalse(fence.explicit)
        assertFalse(fence.reached(2, 4_800, 480, 2_879, fresh = true, routed = true))
        assertFalse(fence.reached(0, 4_800, 480, 2_880, fresh = true, routed = true))
        assertFalse(fence.reached(2, 4_800, 480, 2_880, fresh = false, routed = true))
        assertFalse(fence.reached(2, 4_800, 480, 2_880, fresh = true, routed = false))
        assertTrue(fence.reached(2, 4_800, 480, 2_880, fresh = true, routed = true))
        assertNull(turn.takeFence())
    }

    @Test fun agreedTimeGoodbyeAfterTheCallerConfirmsEndsTheCall() {
        val turn = CallFarewellPlayback()
        turn.afterPairedFlush()
        turn.callerFinal("No problem.", complete = true)
        turn.audioStarted()
        turn.audio(4_800)
        turn.assistantFinal("Uh-huh. Okay. Okay, thank you. I'll see you Friday.")
        turn.audioEnded()
        assertNotNull(turn.takeFence())
    }

    @Test fun dialogueContinuesOnCourtesyQuestionsIncompleteSpeechAndInterruption() {
        val turn = CallFarewellPlayback()
        for ((caller, complete, reply) in listOf(
            Triple("Thank you", true, "You're welcome. Any other questions?"),
            Triple("Okay", true, "Thank you."),
            Triple("I'll think about it", true, "I'll tell you what."),
            Triple("Bye", false, "Okay. Bye"),
            Triple("I have one more question", true, "Did you just say, \"Well, then, let's do this\"?"),
            Triple("How do we end the sales?", true, "When you meet the sales phone, you can say, \"Thank you, we're here.\""),
            Triple("For example", true, "For example, thank you, so let's do it."),
            Triple("What did he say?", true, "The other side said, \"Thank you. Let's do this.\""),
        )) {
            turn.afterPairedFlush()
            turn.callerFinal(caller, complete)
            turn.audioStarted()
            turn.audio(480)
            turn.audioEnded()
            turn.assistantFinal(reply)
            assertNull(turn.takeFence())
        }
        turn.callerFinal("Okay. Bye", complete = true)
        turn.assistantFinal("Okay. Bye")
        turn.audioStarted()
        turn.audio(480)
        turn.cancelCandidate()
        turn.audioEnded()
        assertNull(turn.takeFence())
    }

    @Test fun explicitFarewellWorksWhenAudioEndsBeforeText() {
        val turn = CallFarewellPlayback()
        turn.callerFinal("Okay. Bye", complete = true)
        turn.audioStarted()
        turn.audio(480)
        turn.audioEnded()
        assertNull(turn.takeFence())
        turn.assistantFinal("Okay. Bye")
        val fence = turn.takeFence()
        assertNotNull(fence)
        assertTrue(checkNotNull(fence).explicit)
    }
}
