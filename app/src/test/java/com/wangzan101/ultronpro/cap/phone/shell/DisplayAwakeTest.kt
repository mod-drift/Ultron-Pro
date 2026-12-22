package com.wangzan101.ultronpro.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A self-contained group of virtual screens never sleeps: when the screen is on, it will report user operations on time, and when the screen is released, it will stop; if it cannot report, it will not be tried again;
 * Only the screen interface is recognized and the old interface is not recognized for the default group (user main screen).
 */
class DisplayAwakeTest {
    private val ownGroup = 1 shl 11

    /** Write down the registration cycle tasks and test the "to point" manually. */
    private class Timer {
        val tasks = mutableListOf<Runnable>()
        val cancelled = mutableSetOf<Runnable>()
        fun repeat(r: Runnable): () -> Unit { tasks += r; return { cancelled += r } }
        fun tick() = tasks.toList().forEach { if (it !in cancelled) it.run() }
        val live get() = tasks.count { it !in cancelled }
    }

    @Test fun pokesEachDisplayUntilItIsReleased() {
        val timer = Timer()
        val poked = mutableListOf<Int>()
        val awake = DisplayAwake({ poked += it; true }, timer::repeat)
        awake.start(5)
        awake.start(7)
        timer.tick()
        timer.tick()
        assertEquals(listOf(5, 7, 5, 7), poked)
        awake.stop(5)
        poked.clear()
        timer.tick()
        assertEquals(listOf(7), poked)
        awake.stopAll()
        assertEquals(0, timer.live)
    }

    @Test fun startingTheSameDisplayAgainKeepsOnlyOneTimer() {
        val timer = Timer()
        val awake = DisplayAwake({ true }, timer::repeat)
        awake.start(5)
        awake.start(5)
        assertEquals(1, timer.live)
        awake.stop(5)
        assertEquals(0, timer.live)
    }

    @Test fun givesUpEverywhereOnceThePowerCallIsUnavailable() {
        val timer = Timer()
        var calls = 0
        val awake = DisplayAwake({ calls++; false }, timer::repeat)
        awake.start(5)
        awake.start(7)
        timer.tick()
        assertEquals(0, timer.live)
        // Screens built later will no longer be registered
        awake.start(9)
        assertEquals(0, timer.live)
        assertEquals(1, calls)
    }

    /** When the main screen is off (lock screen), the group of ULTRON-PRO will be put to sleep together: just press the screen number to wake up that group, and the main screen will not touch other screens. */
    private class Wakes(var mainOn: Boolean = false, val available: Boolean = true) {
        var clock = 1_000L
        val woke = mutableListOf<Int>()
        val paused = mutableListOf<Long>()
        fun awake(timer: Timer) = DisplayAwake({ true }, timer::repeat,
            wake = { if (available) { woke += it; true } else false },
            mainOn = { mainOn }, now = { clock }, pause = { paused += it; clock += it })
    }

    @Test fun beforeUseWakesOnlyOurVirtualDisplayWhileMainScreenIsOff() {
        val timer = Timer()
        val w = Wakes(mainOn = false)
        val awake = w.awake(timer)
        awake.start(5)
        timer.tick() // The safety round: the main screen is out, and the group is awakened
        assertEquals(listOf(5), w.woke)
        w.woke.clear()
        awake.beforeUse(0) // Main Screen
        awake.beforeUse(9) // Not the screen here to keep alive
        assertEquals(emptyList<Int>(), w.woke)
        awake.beforeUse(5)
        assertEquals(emptyList<Int>(), w.woke) // The round just woke up
    }

    @Test fun firstUseAfterMainScreenGoesOffWakesAndWaitsOnce() {
        val timer = Timer()
        val w = Wakes(mainOn = true)
        val awake = w.awake(timer)
        awake.start(5)
        awake.beforeUse(5)
        assertEquals(emptyList<Int>(), w.woke) // Main screen: Nothing
        w.mainOn = false
        awake.beforeUse(5)
        assertEquals(listOf(5), w.woke)
        assertEquals(listOf(DisplayAwake.SETTLE_MS), w.paused)
        awake.beforeUse(5)
        assertEquals(listOf(5), w.woke)
        assertEquals(1, w.paused.size)
        //The main screen lights up and then goes off: again for the first time
        w.mainOn = true
        awake.beforeUse(5)
        w.mainOn = false
        awake.beforeUse(5)
        assertEquals(listOf(5, 5), w.woke)
    }

    @Test fun keepAliveTickWakesTheGroupWhileMainScreenIsOff() {
        val timer = Timer()
        val w = Wakes(mainOn = true)
        val awake = w.awake(timer)
        awake.start(5)
        assertEquals(emptyList<Int>(), w.woke)
        w.mainOn = false
        timer.tick()
        assertEquals(listOf(5), w.woke)
        // Wake up just now. 100 ms is to be used: just wait for the rest
        w.clock += 100
        awake.beforeUse(5)
        assertEquals(listOf(DisplayAwake.SETTLE_MS - 100), w.paused)
    }

    @Test fun withoutPerDisplayWakeNothingElseHappens() {
        val timer = Timer()
        val w = Wakes(mainOn = false, available = false)
        val awake = w.awake(timer)
        awake.start(5)
        timer.tick()
        awake.beforeUse(5)
        assertEquals(emptyList<Long>(), w.paused)
        assertEquals(1, timer.live) // It's a good job
    }

    @Test fun onlyDisplaysInTheirOwnGroupAreKeptAwake() {
        assertTrue(DisplayAwake.needed(ownGroup or 1, ownGroup, groupId = 3))
        // Unread group: click the mark at screen construction
        assertTrue(DisplayAwake.needed(ownGroup, ownGroup, groupId = null))
        // No group of its own (returning untrustworthy screen) or actually falling in default group: reporting will keep the main screen of the user intact
        assertFalse(DisplayAwake.needed(1, ownGroup, groupId = null))
        assertFalse(DisplayAwake.needed(ownGroup, ownGroup, groupId = 0))
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class OldPower { fun userActivity(time: Long, event: Int, flags: Int) {} }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class NewPower {
        fun userActivity(time: Long, event: Int, flags: Int) {}
        fun userActivity(displayId: Int, time: Long, event: Int, flags: Int) {}
    }

    @Test fun picksOnlyThePerDisplayUserActivity() {
        assertNull(DisplayAwake.userActivityMethod(OldPower::class.java))
        val m = DisplayAwake.userActivityMethod(NewPower::class.java)
        assertNotNull(m)
        m!!
        assertEquals(4, m.parameterCount)
        assertEquals(Int::class.javaPrimitiveType, m.parameterTypes[0])
    }
}
