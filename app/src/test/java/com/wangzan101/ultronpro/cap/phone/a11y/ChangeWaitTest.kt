package com.wangzan101.ultronpro.cap.phone.a11y

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeWaitTest {
    private val before = IntArray(288) { 200 }
    private val after = IntArray(288) { 20 }
    /** The intermediate state where the picture is different every 50 ms (still drawing, playing). */
    private fun moving(t: Long) = IntArray(288) { ((t / 50 * 37 + it * 11) % 256).toInt() }

    /** Fake clock: sleep advances time; frameAt/lastEventAt gives the picture and the latest event time by time. */
    private class Fake(
        val frameAt: (Long) -> IntArray?,
        val lastEventAt: (Long) -> Long = { -10_000 },
        val treeChangedAt: Long = Long.MAX_VALUE,
    ) {
        var now = 0L
        suspend fun run(before: IntArray?, fallback: (suspend () -> Boolean)? = null) = ChangeWait.awaitStableChange(
            now = { now },
            sleep = { now += it },
            frame = { frameAt(now) },
            quietForMs = { now - lastEventAt(now) },
            treeChanged = { now >= treeChangedAt },
            beforeFrame = before,
            fallback = fallback,
        )
    }

    @Test fun slowPageChangeIsReportedAfterFramesSettle() = runTest {
        // Page 1.2 s until the drawing is finished; the event is quiet and the control tree is not changed (self-draw interface)
        val f = Fake(frameAt = { t -> when { t < 1_200 -> before; t < 1_600 -> moving(t); else -> after } })
        assertTrue(f.run(before))
        assertTrue("waited for the frame to settle, at ${f.now}", f.now >= 1_600)
        assertTrue(f.now <= ChangeWait.CAP_MS)
    }

    @Test fun fastPathReturnsAsSoonAsChangeIsStable() = runTest {
        val f = Fake(frameAt = { t -> if (t < 100) before else after })
        assertTrue(f.run(before))
        assertTrue("returned early, at ${f.now}", f.now <= 2 * ChangeWait.POLL_MS)
    }

    @Test fun normalPageChangeReturnsSoonAfterEventsQuiet() = runTest {
        // Normal page flip: the event continues to 100 ms, the control tree and the image are changed, the image is stable: quiet and short
        val f = Fake(frameAt = { t -> if (t < 100) before else after }, lastEventAt = { t -> minOf(t, 100) }, treeChangedAt = 50)
        assertTrue(f.run(before))
        assertTrue("returned at ${f.now}", f.now in 100 + ChangeWait.SETTLED_QUIET_MS..100 + ChangeWait.SETTLED_QUIET_MS + ChangeWait.POLL_MS)
    }

    @Test fun treeChangeWhileFrameStillMovingWaitsFullQuiet() = runTest {
        // The tree is changing, the image is still on the transition
        val f = Fake(frameAt = { t -> if (t < 800) moving(t) else after }, lastEventAt = { t -> minOf(t, 100) }, treeChangedAt = 50)
        assertTrue(f.run(before))
        assertTrue("returned at ${f.now}", f.now >= 100 + ChangeWait.QUIET_MS)
    }

    @Test fun neverStillPageWithTreeChangeReturnsFast() = runTest {
        // Video, live: The footage is moving, but the event is quiet, the control tree has changed, and there's no need to wait until the footage stops
        val f = Fake(frameAt = ::moving, treeChangedAt = 0)
        assertTrue(f.run(before))
        assertTrue("returned at ${f.now}", f.now <= ChangeWait.POLL_MS)
    }

    @Test fun nothingChangesReturnsFalseAtCap() = runTest {
        val f = Fake(frameAt = { before })
        assertFalse(f.run(before))
        assertTrue(f.now >= ChangeWait.CAP_MS)
        assertTrue(f.now < ChangeWait.CAP_MS + ChangeWait.POLL_MS)
    }

    @Test fun waitsForEventQuietBeforeJudging() = runTest {
        // Control tree changed from the beginning, but the event continued to 1 s
        val f = Fake(frameAt = { after }, lastEventAt = { t -> minOf(t, 1_000) }, treeChangedAt = 0)
        assertTrue(f.run(before))
        assertTrue("judged at ${f.now}", f.now >= 1_000 + ChangeWait.SETTLED_QUIET_MS)
    }

    @Test fun treeChangeWithoutFrameCounts() = runTest {
        // No image (preview frame not available): only control tree
        val f = Fake(frameAt = { null }, treeChangedAt = 900)
        assertTrue(f.run(null))
        assertTrue(f.now in 900..ChangeWait.CAP_MS)
    }

    @Test fun stillAnimatingAtCapButChangedCountsAsChanged() = runTest {
        val f = Fake(frameAt = ::moving)
        assertTrue(f.run(before))
        assertTrue(f.now >= ChangeWait.CAP_MS)
    }

    @Test fun eventsNeverQuietDecidesAtCapWithCurrentState() = runTest {
        // The event continues (such as a progress bar): when the upper limit is reached, the conclusion is drawn based on the current state.
        val changed = Fake(frameAt = { after }, lastEventAt = { it }, treeChangedAt = 0)
        assertTrue(changed.run(before))
        assertTrue(changed.now >= ChangeWait.CAP_MS)
        assertFalse(Fake(frameAt = { before }, lastEventAt = { it }).run(before))
    }

    @Test fun fallbackRunsAtProbeWhenPrimaryHasNoEffect() = runTest {
        var fallbackAt = -1L
        val f = Fake(
            frameAt = { t -> if (fallbackAt in 0..t) after else before },
            lastEventAt = { t -> if (fallbackAt in 0..t) fallbackAt else -10_000 },
        )
        val changed = f.run(before) {
            fallbackAt = f.now
            true
        }
        assertTrue(changed)
        assertTrue("fallback triggered at $fallbackAt", fallbackAt == ChangeWait.PROBE_MS)
        assertTrue("settled at ${f.now}", f.now in (ChangeWait.PROBE_MS + ChangeWait.QUIET_MS)..(ChangeWait.PROBE_MS + ChangeWait.QUIET_MS + ChangeWait.POLL_MS))
    }

    @Test fun fallbackSkippedWhenPrimaryAlreadyAnimatingOrEmittingEvents() = runTest {
        var calls = 0
        // The screen has started to move at 550 ms, and the backup click cannot be accidentally triggered.
        val animating = Fake(frameAt = { t -> when { t < 300 -> before; t < 900 -> moving(t); else -> after } })
        assertTrue(animating.run(before) { calls++; true })
        assertTrue(calls == 0)

        // 550 ms has not been quiet and can't get a patch
        val noisy = Fake(
            frameAt = { t -> if (t < 800) before else after },
            lastEventAt = { t -> minOf(t, 700) },
            treeChangedAt = 800,
        )
        assertTrue(noisy.run(before) { calls++; true })
        assertTrue(calls == 0)
    }

    @Test fun fallbackExtendsDeadlineAndSkippedFallbackKeepsOriginalCap() = runTest {
        // The alternative channel changes after the 550 ms triggers the page to 2_700K3KT (over the original 2_500 ms limit) and the new window can still wait
        var fallbackAt = -1L
        val extended = Fake(frameAt = { t -> if (t < 2_700) before else after })
        assertTrue(extended.run(before) { fallbackAt = extended.now; true })
        assertTrue(fallbackAt == ChangeWait.PROBE_MS)
        assertTrue("settled at ${extended.now}", extended.now in 2_700..(ChangeWait.PROBE_MS + ChangeWait.CAP_MS))

        // Backway to false (no available backup target), 2_5002KT ends, double the time
        val noTarget = Fake(frameAt = { before })
        assertFalse(noTarget.run(before) { false })
        assertTrue("ended at ${noTarget.now}", noTarget.now in ChangeWait.CAP_MS..(ChangeWait.CAP_MS + ChangeWait.POLL_MS))
    }
}
