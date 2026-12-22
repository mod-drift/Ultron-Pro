package com.wangzan101.ultronpro.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStopReasonTest {
    @Test fun closingMediaAfterTakeoverDoesNotReplaceHistoryOutcome() {
        val stop = CallStopReason()
        val takeover = CallText.legacy("Stopped AI. Call the system dialer")
        assertTrue(stop.record(takeover))
        assertFalse(stop.record(CallText.legacy("AI audio connection failed, telephones processed by system")))
        stop.refine(CallText.legacy("Accomplished AI limit of time"), CallText.legacy("Time limit reached, Android hung up"))
        assertEquals(takeover, stop.value)
    }

    @Test fun aGenuineMediaFailureStaysRecordedWhenCallLaterEnds() {
        val stop = CallStopReason()
        val mediaFailure = CallText.legacy("AI audio connection failed, telephones processed by system")
        assertTrue(stop.record(mediaFailure))
        assertFalse(stop.record(CallText.legacy("The call is over")))
        assertEquals(mediaFailure, stop.value)
    }

    @Test fun timeoutMayBeRefinedWithItsOwnTelecomResult() {
        val stop = CallStopReason()
        val timeout = CallText.legacy("Accomplished AI limit of time")
        assertTrue(stop.record(timeout))
        stop.refine(timeout, CallText.legacy("Time limit reached, Android hung up"))
        assertEquals(CallText.legacy("Time limit reached, Android hung up"), stop.value)
    }
}
