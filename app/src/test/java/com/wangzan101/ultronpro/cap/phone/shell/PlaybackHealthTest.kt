package com.wangzan101.ultronpro.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHealthTest {
    @Test
    fun headStallNeedsFrozenHeadAndLiveAudio() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        // No header observations, no data: not dead
        assertFalse(d.headStalled(10_000))

        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(0, 1_000)
        // Data is moving, head is freezing, 500 ms: is not yet at the threshold
        assertFalse(d.headStalled(1_500))
        // I'm freezing. 1s:Die.
        assertTrue(d.headStalled(2_100))

        // Head's gone again: live
        d.recordPlaybackHead(240, 2_200)
        assertFalse(d.headStalled(2_600))
    }

    @Test
    fun headStallCoversSilentDeathWithUnplayedAudio() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000) // 240 framed in track
        d.recordPlaybackHead(240, 1_100) // It's all over
        d.recordWrite(960, 1_200) // 480 frame again
        // The data stopped, but the track was still pressed on the 480 frame, and the head was still still on: silent death
        assertTrue(d.headStalled(9_000))
    }

    @Test
    fun headStallClearsWhenTrackDrainsEverything() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(240, 1_100)
        // Finishing, no new data: normal silence, not death
        assertFalse(d.headStalled(9_000))
    }

    @Test
    fun headStallResetsAcrossFlushEpochs() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(0, 1_000)
        assertTrue(d.headStalled(2_100))
        // Breaking the new era of flush:. Old observations no longer count
        d.recordTrackFlush()
        assertFalse(d.headStalled(3_000))
    }

    @Test
    fun trackQueueAccountsWrittenPrimeAndHead() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(960, 100) // 480 frame data
        d.recordPrime(480) // 240 frame-led silent
        assertEquals(-1L, d.trackQueuedFrames()) // Head unknown
        d.recordPlaybackHead(240, 200)
        assertEquals(480 + 240 - 240L, d.trackQueuedFrames())
    }

    @Test
    fun rebuildPolicyThrottlesAndEventuallyGivesUp() {
        val p = ShellCallAudio.PlaybackRebuildPolicy(maxInWindow = 3, windowMs = 15_000, minIntervalMs = 1_000)
        assertFalse(p.throttled(0))
        assertTrue(p.allow(0))
        assertTrue(p.throttled(500))
        assertFalse(p.throttled(1_000))
        assertTrue(p.allow(1_000))
        assertTrue(p.allow(2_000))
        // Window 4: Drop, return system
        assertFalse(p.allow(3_000))
        // The window slipped and it was okay
        assertTrue(p.allow(16_500))
    }
}
