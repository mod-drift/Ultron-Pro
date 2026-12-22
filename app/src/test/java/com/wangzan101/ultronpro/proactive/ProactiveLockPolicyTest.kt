package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.proactive.ProactiveLockPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveLockPolicyTest {
    // Three down.:Just do as you're going back.,I'll pay you back and read it as a notice bar.(When you read it, you'll say it. caughtUp). There are other tests if you can't read it.
    private fun ProactiveLockPolicy.startOk(locked: Boolean, connected: Boolean) = start(locked, connected).also { if (Action.CatchUp in it) caughtUp() }
    private fun ProactiveLockPolicy.unlockedOk(connected: Boolean) = unlocked(connected).also { if (Action.CatchUp in it) caughtUp() }
    private fun ProactiveLockPolicy.connectedOk(locked: Boolean, nowMs: Long) = connected(locked, nowMs).also { if (Action.CatchUp in it) caughtUp() }

    @Test fun startUnlockedRebinds() = assertEquals(listOf(Action.Rebind), ProactiveLockPolicy(0).start(locked = false, connected = false))

    @Test fun startLockedKeepsTheStoredLockTime() {
        val p = ProactiveLockPolicy(100)
        assertEquals(emptyList<Action>(), p.startOk(locked = true, connected = false))
        assertEquals(100L, p.lockedAtMs)
        // The same lock is in the same lock and the lock is not changed
        assertEquals(emptyList<Action>(), p.locked(500, connected = false))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
    }

    @Test fun lockPersistsOnceAndUnbinds() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        assertEquals(listOf(Action.PersistLockedAt(1_000), Action.Unbind), p.locked(1_000, connected = true))
        assertEquals(listOf(Action.Unbind), p.locked(2_000, connected = true))
        assertEquals(emptyList<Action>(), p.locked(3_000, connected = false))
        assertEquals(1_000L, p.lockedAtMs)
    }

    @Test fun unlockRebindsOrCatchesUpWhenStillConnected() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        p.locked(1_000, connected = true)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(emptyList<Action>(), p.unlockedOk(connected = false)) // Unlocked. No repeat
        p.locked(2_000, connected = true)
        // Untied, unconnected: no more "connected" to pay directly
        assertEquals(listOf(Action.CatchUp), p.unlockedOk(connected = true))
    }

    @Test fun connectedWhileUnlockedCatchesUpAndWhileLockedUnbinds() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = false)
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 10))
        assertEquals(listOf(Action.PersistLockedAt(20), Action.Unbind), p.connectedOk(locked = true, nowMs = 20))
    }

    @Test fun postIgnoredBeforeTheLockBroadcastMovesTheLockTimeBack() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        // The service reads the lock, omits the 900 notification; the broadcast arrived at 1000
        assertEquals(listOf(Action.PersistLockedAt(899), Action.Unbind), p.ignoredWhileLocked(900, connected = true))
        assertEquals(emptyList<Action>(), p.locked(1_000, connected = false))
        assertEquals(899L, p.lockedAtMs)
        // Move the earlier one forward, stay still later
        assertEquals(listOf(Action.PersistLockedAt(799)), p.ignoredWhileLocked(800, connected = false))
        assertEquals(emptyList<Action>(), p.ignoredWhileLocked(950, connected = false))
        assertEquals(799L, p.lockedAtMs)
    }

    // ---- Overdue catch-up: The lock screen time is left at the beginning of the earliest locked period that has not yet been made up ----

    // "Locking" Notification N to send out a lock unlocking (relocking) before the locking, "Locking" when it's locked, "Locking" and "Linking": the catch is covered with N
    @Test fun relockBeforeTheListenerConnectsKeepsTheEarlierLockTime() {
        val p = ProactiveLockPolicy(0)
        assertEquals(listOf(Action.CatchUp), p.startOk(locked = false, connected = true))
        assertEquals(listOf(Action.PersistLockedAt(1_000), Action.Unbind), p.locked(1_000, connected = true))
        val postedN = 2_000L
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        // It's locked before it even goes up: no moving back, no saving
        assertEquals(emptyList<Action>(), p.locked(3_000, connected = false))
        assertEquals(listOf(Action.Unbind), p.connectedOk(locked = true, nowMs = 3_500))
        assertEquals(1_000L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 4_000))
        assertTrue("Payback starts before N", p.lockedAtMs < postedN)
        // Overtake: Next lock screens are always marked for the new lock time
        assertEquals(listOf(Action.PersistLockedAt(5_000), Action.Unbind), p.locked(5_000, connected = true))
        assertEquals(5_000L, p.lockedAtMs)
    }

    // It was locked when the process was up, and it was locked before the first time: keep the locks in place until it was actually recovered
    @Test fun lockBeforeTheFirstConnectAfterStartKeepsTheStoredLockTime() {
        val p = ProactiveLockPolicy(100)
        assertEquals(listOf(Action.Rebind), p.startOk(locked = false, connected = false))
        assertEquals(emptyList<Action>(), p.locked(500, connected = false))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 600))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.PersistLockedAt(900)), p.locked(900, connected = false))
    }

    @Test fun severalFlapsBeforeAConnectKeepTheFirstLockTime() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        p.locked(1_000, connected = true)
        for (t in listOf(2_000L, 3_000L, 4_000L)) {
            assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
            assertEquals(emptyList<Action>(), p.locked(t, connected = false))
        }
        assertEquals(listOf(Action.Unbind), p.connectedOk(locked = true, nowMs = 4_500))
        p.unlockedOk(connected = false)
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 5_000))
        assertEquals(1_000L, p.lockedAtMs)
    }

    // Normal lock-down: every time you collect, the next lock is stored
    @Test fun eachLockAfterACatchUpPersistsItsOwnTime() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        for (t in listOf(1_000L, 2_000L, 3_000L)) {
            assertEquals(listOf(Action.PersistLockedAt(t), Action.Unbind), p.locked(t, connected = true))
            assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
            assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = t + 100))
            assertEquals(t, p.lockedAtMs)
        }
        // We've been able to untie them, we've been able to recoup them all the time
        p.locked(4_000, connected = true)
        assertEquals(listOf(Action.CatchUp), p.unlockedOk(connected = true))
        assertEquals(listOf(Action.PersistLockedAt(5_000)), p.locked(5_000, connected = false))
    }

    // When there's a debt, the notice that's passed can only move the locking time forward
    @Test fun ignoredWhileOwedOnlyMovesTheTimeEarlier() {
        val p = ProactiveLockPolicy(1_000)
        p.startOk(locked = false, connected = false)
        assertEquals(emptyList<Action>(), p.ignoredWhileLocked(1_500, connected = false))
        assertEquals(1_000L, p.lockedAtMs)
        assertEquals(listOf(Action.PersistLockedAt(799)), p.ignoredWhileLocked(800, connected = false))
        assertEquals(799L, p.lockedAtMs)
        p.unlockedOk(connected = false)
        assertEquals(listOf(Action.Unbind), p.ignoredWhileLocked(900, connected = true))
        assertEquals(799L, p.lockedAtMs)
    }

    // The notification bar at the time of receipt cannot be read (the listening was just disconnected, the system was dropped): this time it is no longer available and is still due.
    // You cannot move the lock screen time back the next time you lock the screen - the batch still in the notification bar was sent before it, and you can never make up for it if you move it back.
    @Test fun aCatchUpThatCouldNotReadTheShadeIsStillOwed() {
        val p = ProactiveLockPolicy(100_000)
        p.start(locked = true, connected = false)
        assertEquals(listOf(Action.Rebind), p.unlocked(connected = false))
        // Linked, paid for -- but read the notice board failed, nobody said caughtUp
        assertEquals(listOf(Action.CatchUp), p.connected(locked = false, nowMs = 160_000))
        assertTrue(p.catchUpOwed)
        // Locked again: the locking time is left at the beginning of the previous section, without any new ones
        assertEquals(listOf(Action.Unbind), p.locked(nowMs = 200_000, connected = true))
        assertEquals(100_000L, p.lockedAtMs)
        // Unlock, link: This time it's read, the 150 that's coming out of the "post-lock screen" range
        p.unlocked(connected = false)
        assertEquals(listOf(Action.CatchUp), p.connected(locked = false, nowMs = 260_000))
        val earlier = com.wangzan101.ultronpro.core.proactive.NoticeRecord("k", "com.chat", 150_000, "t", "x")
        assertEquals(listOf(earlier), com.wangzan101.ultronpro.core.proactive.CatchUp.select(listOf(earlier), enabledAtMs = 0, lastLockedAtMs = p.lockedAtMs - 5_000))
        p.caughtUp()
        assertEquals(false, p.catchUpOwed)
        // And then after that, next time you'll remember your time on the screen
        assertEquals(listOf(Action.PersistLockedAt(300_000), Action.Unbind), p.locked(nowMs = 300_000, connected = true))
    }

    // If you still have a chance to try again, you can't lock it, you can listen to it, you can't untie it, you can't connect it, you can't try it
    @Test fun anOwedCatchUpIsRetriedWhenPossible() {
        val p = ProactiveLockPolicy(0)
        p.start(locked = false, connected = true)
        assertTrue(p.catchUpOwed)
        assertEquals(listOf(Action.CatchUp), p.retry(locked = false, connected = true))
        assertEquals(emptyList<Action>(), p.retry(locked = true, connected = true))
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = false))
        p.caughtUp()
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = true))
        // Not in the locked section
        p.locked(1_000, connected = true)
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = true))
    }
}
