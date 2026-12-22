package com.wangzan101.ultronpro.capsule.region

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the capsule is put away or removed (screen locked, screen turned off, full-screen app, ULTRON-PRO brought to the foreground, or capsule closed, go to hide), the ongoing frame selection must be ended at the same time:
 * Turn off the freeze frame, and the end of the frame selection will run as usual (restore the hidden floating layer, reset the screenshot mark), and no longer hang the selection down.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegionSessionTest {
    private class Capture {
        var capturing = false
        var frameOpen = false
        var restored = false
        var attached = false
    }

    /** The same shape as runRegionCapture: take a screenshot first (maybe wait), then open the freeze frame and wait for the user, and finish in finally. */
    private suspend fun run(session: RegionSession, c: Capture, openFrame: Boolean) {
        val job = kotlin.coroutines.coroutineContext.job
        session.begin(job)
        c.capturing = true
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                if (openFrame) {
                    c.frameOpen = true
                    session.attach { c.frameOpen = false }
                    cont.invokeOnCancellation { c.frameOpen = false }
                }
            }
            c.attached = true
        } finally {
            session.finished(job)
            c.restored = true
            c.capturing = false
        }
    }

    @Test fun endClosesTheFrozenFrameAndRunsTheCleanup() = runTest {
        val session = RegionSession()
        val c = Capture()
        launch { run(session, c, openFrame = true) }
        runCurrent()
        assertTrue(c.frameOpen)
        assertTrue(c.capturing)
        session.end()
        assertFalse(c.frameOpen)
        runCurrent()
        assertFalse(c.capturing)
        assertTrue(c.restored)
        assertFalse(c.attached)
    }

    @Test fun endBeforeTheFrameOpensStillResetsCapturing() = runTest {
        val session = RegionSession()
        val c = Capture()
        launch { run(session, c, openFrame = false) }
        runCurrent()
        session.end()
        runCurrent()
        assertFalse(c.capturing)
        assertTrue(c.restored)
    }
}
