package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockStateTest {
    private var interactive = false
    private var keyguardLocked = true
    private var deviceLocked = true
    private var reads = 0

    private fun TestScope.lockState() = LockState({ reads++; LockState.Reading(interactive, keyguardLocked, deviceLocked) }, backgroundScope)

    private fun TestScope.tick() {
        advanceTimeBy(DeviceStateWatcher.POLL_MS)
        runCurrent()
    }

    // The unlocked broadcast came before the lock interface went off: read or locked, then there was no broadcast, and you had to see the unlocked
    @Test fun unlockSeenWithoutAnotherBroadcast() = runTest {
        val lock = lockState()
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        interactive = true
        lock.refresh() // SCREEN_ON or USER_PRESENT: is on. The lock interface is still in
        tick()
        assertFalse(passed)
        deviceLocked = false // Device is really unlocked (lock interface back), no broadcast
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())

        // Read it again after unlocking
        val unlocked = reads
        repeat(10) { tick() }
        assertEquals(unlocked, reads)
    }

    // #638: Polling does not stop when the screen is turned off; broadcasts for turning on the screen and unlocking do not come, and polling must continue automatically.
    // The old guard stopped reading with a flashshot (interactive=false) and left a SCREEN_ON in "Wait till you unlock your cell phone."
    @Test fun screenOnAndUnlockSeenWithoutAnyBroadcast() = runTest {
        val lock = lockState() // Turn it off, lock it
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        val dark = reads
        repeat(5) { tick() } // Also read during the off screen: no radio after the light screen can be relied upon
        assertTrue(reads > dark)
        assertFalse(passed)

        interactive = true // Lightscreen, SCREEN_ON. Not here
        tick()
        assertFalse(passed) // The equipment is still locked
        deviceLocked = false // Unlocking, USER_PRESENT
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Part of ROM lock-up interface is back off (keyguardLocked has false), and the device is still unlocked (deviceLocked still true):
    // The question cannot be stopped because the lock-in is gone, otherwise deviceLocked will never read false, and the task card is "Wait until you unlock your cell phone."
    @Test fun unlockSeenWhenKeyguardClearsBeforeDevice() = runTest {
        interactive = true
        keyguardLocked = true
        deviceLocked = true
        val lock = lockState()
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        keyguardLocked = false // Lock Screen Interface Back
        tick()
        assertFalse(passed) // The equipment is still locked. It can't be released
        deviceLocked = false // The device is really unlocked. There's no radio
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Reread the subscription at the beginning: the missing flash screen / unlocks without waiting for another round of questions
    @Test fun staleLockedHealsOnSubscribe() = runTest {
        val lock = lockState() // When creating read: shut down, locked
        interactive = true
        deviceLocked = false // The system is actually unlocked, but there is no radio, no subscriber is reading it

        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent() // Subscriptions begin, read again now, without waiting for the first 500 ms
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Nobody reads this when they look at it
    @Test fun noReadsWithoutSubscribers() = runTest {
        interactive = true
        val lock = lockState()
        runCurrent()
        val start = reads
        repeat(10) { tick() }
        assertEquals(start, reads)
        assertTrue(lock.locked.value)
    }
}
