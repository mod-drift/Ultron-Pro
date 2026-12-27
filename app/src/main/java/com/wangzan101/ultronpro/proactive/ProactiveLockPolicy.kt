package com.wangzan101.ultronpro.proactive

/**
 * What to do when monitoring the lock screen / unlock: pure logic, [ProactiveRuntime] only follow the return action.
 *
 * A single "lock" starts from seeing the lock for the first time until it is unlocked; The lock screen time is only recorded once at the beginning of this segment.
 * If the service skips a notification because it's locked, it counts as being locked and moves the lock screen time forward to before that notification:
 * When the broadcast arrives late, notifications sent after the screen lock or before the lock time can be added after unlocking.
 * Processes start when locked: using the stored lock screen time (earlier times only add more, duplicates are blocked by deduplication).
 *
 * Supplementary collection is "owed": owed at the start of a lock, and at [start]. Giving [Action.CatchUp] only lets the caller read the notification bar,
 * Read it as 'Reply to the caller' ([caughtUp]) — reading the notification bar may fail (monitoring just disconnected, system throws an exception), so that time is essentially not supplemented:
 * Even if you still use the action, the next time the lock screen moves the lock time back, the batch still in the notification bar will fall before it and can never be restored.
 * If you owe something, try again if you get the chance ([retry]).
 * Owe Shi Xin a lock period without moving the lock screen time forward (after unlocking and before monitoring connection, it locked again; that time the re-registration hasn't been done yet, moving backward misses the notifications sent in the middle);
 * Skipped notifications can still be moved forward.
 */
class ProactiveLockPolicy(lockedAtMs: Long) {
    sealed interface Action {
        /** Save the lock screen time (the supplementary charge counts accordingly). */
        data class PersistLockedAt(val atMs: Long) : Action
        /** Please unbind the system to listen (only meaningful when connected). */
        data object Unbind : Action
        /** Please re-bind the listening system to the system. */
        data object Rebind : Action
        /** Read the notification bar once and make up for the message sent during the lock screen. */
        data object CatchUp : Action
    }

    var lockedAtMs: Long = lockedAtMs
        private set
    var inLockedSpell: Boolean = false
        private set
    /** There was a time when the supplementary collection hadn't been done yet: [lockedAtMs] was the earliest segment with a locked beginning that hadn't been made up yet. */
    var catchUpOwed: Boolean = true
        private set

    /** Start watching the lock screen status (function is on when the feature is on or when a process starts). */
    fun start(locked: Boolean, connected: Boolean): List<Action> {
        // The saved lock screen time after the time has not yet been replenished
        catchUpOwed = true
        if (locked) {
            inLockedSpell = true
            return if (connected) listOf(Action.Unbind) else emptyList()
        }
        inLockedSpell = false
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    fun locked(nowMs: Long, connected: Boolean): List<Action> {
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            // Last time I made up the deadline, I still owed the lock screen time at the beginning of that segment
            if (!catchUpOwed) {
                catchUpOwed = true
                lockedAtMs = nowMs
                out += Action.PersistLockedAt(nowMs)
            }
        }
        if (connected) out += Action.Unbind
        return out
    }

    fun unlocked(connected: Boolean): List<Action> {
        if (!inLockedSpell) return emptyList()
        inLockedSpell = false
        // If you don't unbind successfully (and remain connected), there will be no more 'connection' and you will be charged directly
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    /** The service read it as locked and skipped a notification issued by [postedAtMs]. */
    fun ignoredWhileLocked(postedAtMs: Long, connected: Boolean): List<Action> {
        val before = postedAtMs - 1
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            // When owing to back payments, only move forward
            if (!catchUpOwed || before < lockedAtMs) {
                lockedAtMs = before
                out += Action.PersistLockedAt(before)
            }
            catchUpOwed = true
        } else if (before < lockedAtMs) {
            lockedAtMs = before
            out += Action.PersistLockedAt(before)
        }
        if (connected) out += Action.Unbind
        return out
    }

    /** The system connected the monitor: if it's locked, ask it to unbind; if not, re-collect it. */
    fun connected(locked: Boolean, nowMs: Long): List<Action> =
        if (locked) locked(nowMs, connected = true) else listOf(catchUp())

    /** Let the calling party make up the charges; Haven't returned it yet, waiting for it to say it's pronounced ([caughtUp]). */
    private fun catchUp(): Action = Action.CatchUp

    /** The call to read the notification bar read as (even if it reads empty): the owed items have been repaid. */
    fun caughtUp() {
        catchUpOwed = false
    }

    /** Still owed for supplementary collection, now unlocked, monitoring continued: try again. In other cases, do nothing (wait for the locked ones to unlock; wait for the unconnected ones to connect, and then the fee will be restored). */
    fun retry(locked: Boolean, connected: Boolean): List<Action> =
        if (catchUpOwed && !locked && !inLockedSpell && connected) listOf(catchUp()) else emptyList()
}
