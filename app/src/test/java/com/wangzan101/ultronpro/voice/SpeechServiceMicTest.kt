package com.wangzan101.ultronpro.voice

import android.Manifest
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the identification service says it has no authority, who lacks authority: Only when all three are confirmed is it said to be an identification service. */
class SpeechServiceMicTest {
    private val mic = Manifest.permission.RECORD_AUDIO
    private val granted = PackageInfo.REQUESTED_PERMISSION_GRANTED

    // I've applied, I've applied, I've applied, I've failed, I've read: I know what I mean
    @Test fun readsTheRecordPermissionOfAnotherApp() {
        assertEquals(ServiceMic.Missing, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(granted, 0)))
        assertEquals(ServiceMic.Granted, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(0, granted)))
        // There's another spot in the tag. Just the one who gave it to me
        assertEquals(ServiceMic.Granted, SpeechServiceMic.of(arrayOf(mic), intArrayOf(granted or 1)))
        assertEquals(ServiceMic.Missing, SpeechServiceMic.of(arrayOf(mic), intArrayOf(1)))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(arrayOf("a.b.OTHER"), intArrayOf(granted)))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(null, null))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(emptyArray(), intArrayOf()))
        // Application, but not read or correct: no conclusion
        assertEquals(ServiceMic.Unknown, SpeechServiceMic.of(arrayOf(mic), null))
        assertEquals(ServiceMic.Unknown, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(granted)))
    }

    // This time, what service is used: it's called by name; defaults set by the unnamed visual system; this machine cannot recognize
    @Test fun theServiceInUseIsTheNamedOneOrTheSystemDefaultNeverAGuess() {
        assertEquals("a.named", SpeechServiceMic.used("a.named", onDevice = false) { "a.default" })
        assertEquals("a.default", SpeechServiceMic.used(null, onDevice = false) { "a.default" })
        assertNull(SpeechServiceMic.used(null, onDevice = false) { null })
        assertNull(SpeechServiceMic.used(null, onDevice = true) { "a.default" })
        assertNull(SpeechServiceMic.used("a.named", onDevice = true) { "a.default" })
    }

    // All three are identified for lack of recognition services; one is not so sure
    @Test fun onlyAConfirmedMissingPermissionNamesTheService() {
        val asked = mutableListOf<String>()
        fun missing(self: Boolean, pkg: String?, state: ServiceMic) =
            SpeechServiceMic.missing(self, pkg, { asked += it; state }, { "Name: of.$it" })
        assertEquals(SpeechServiceTarget("a.svc", "Name: of.a.svc"), missing(true, "a.svc", ServiceMic.Missing))
        // It has powers, it does not apply, it cannot be found: as it stands
        assertNull(missing(true, "a.svc", ServiceMic.Granted))
        assertNull(missing(true, "a.svc", ServiceMic.NotRequested))
        assertNull(missing(true, "a.svc", ServiceMic.Unknown))
        // I don't know what service it is: no investigation, no talking
        asked.clear()
        assertNull(missing(true, null, ServiceMic.Missing))
        assertNull(missing(true, " ", ServiceMic.Missing))
        // ULTRON-PRO itself does not have the permission to record: solve your own problems first, don’t talk about others
        assertNull(missing(false, "a.svc", ServiceMic.Missing))
        assertEquals(emptyList<String>(), asked)
    }

    // The name is used by the other apps: one line, short
    @Test fun theLabelIsFlattenedAndCapped() {
        assertEquals("System, voice, engine", SpeechServiceMic.clean("  System \n voice \t engine "))
        assertEquals(40, SpeechServiceMic.clean("Long".repeat(200)).length)
        assertEquals("", SpeechServiceMic.clean(" \n "))
    }
}
