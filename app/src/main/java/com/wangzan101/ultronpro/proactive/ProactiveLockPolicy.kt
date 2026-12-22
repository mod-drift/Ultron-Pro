package com.wangzan101.ultronpro.proactive

/**
 * What to do when monitoring when locking/unlocking the screen: pure logic, [ProactiveRuntime] only follows the returned action.
 *
 * One lock starts with the first sight of the lock, until the lock is lifted; the screen is closed only once at the beginning of this period.
 * When the service skips a notification because it is locked, it is considered to be locked, and the lock screen time is moved forward to before this notification:
 * When the broadcast is late, notifications sent after locking the screen and before recording the lock screen time can also be made up after unlocking.
 * The process is started when it is locked: the saved lock screen time is used (earlier, it will only make up for more, and duplicates will be blocked by deduplication).
 *
 * The catch-up is "a debt": a lock-in starts with a key and a [start]. The only thing that gives is a caller to read the notice bar
 * After the reading is completed, the caller must say ([caughtUp]) before it is considered satisfactory - reading the notification bar may fail (the monitor has just been disconnected and the system threw an exception), and that time it means there is no repair:
 * Even if the action is given, if the lock screen time is moved back the next time the screen is locked, the batch that is still in the notification bar will fall before it and cannot be made up again.
 * Try again when you have a chance ([retry]).
 * A new paragraph, when owed, that would not move the locking time back (after unlocking, before listening, before the patching, and then the notification from the middle was omitted);
 * Skipped notifications can still be moved forward.
 */
class ProactiveLockPolicy(lockedAtMs: Long) {
    sealed interface Action {
        /** Save the lock screen time (recharge will be calculated based on it). */
        data class PersistLockedAt(val atMs: Long) : Action
        /** Please unbind the monitoring system (only meaningful when connected). */
        data object Unbind : Action
        /** Please re-bind the system to monitor. */
        data object Rebind : Action
        /** Read the notification bar once and catch the messages sent during the lock screen. */
        data object CatchUp : Action
    }

    var lockedAtMs: Long = lockedAtMs
        private set
    var inLockedSpell: Boolean = false
        private set
    /** There is a time when the catch-up has not been done yet: [lockedAtMs] is the earliest locked beginning that has not yet been made up for. */
    var catchUpOwed: Boolean = true
        private set

    /** Start looking at the lock screen state (the function is on, or the function is on when the process is started). */
    fun start(locked: Boolean, connected: Boolean): List<Action> {
        // I haven't got it since the locking time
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
            // The last catch-up is still outstanding: the lock screen time remains at the beginning of that period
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
        // Without the untie, there's no "link" to make up for it
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    /** The service reads locked and skips a notification sent by [postedAtMs]. */
    fun ignoredWhileLocked(postedAtMs: Long, connected: Boolean): List<Action> {
        val before = postedAtMs - 1
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            // When you're in debt, move forward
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

    /** The system has connected the monitor: if it is locked, ask it to unbind it, and if it is not locked, re-secure it. */
    fun connected(locked: Boolean, nowMs: Long): List<Action> =
        if (locked) locked(nowMs, connected = true) else listOf(catchUp())

    /** Let the caller catch up; if it hasn’t been returned yet, wait until it says it has been read ([caughtUp]). */
    private fun catchUp(): Action = Action.CatchUp

    /** The caller reads the notification bar as (it counts as empty if it is read): What is owed is paid. */
    fun caughtUp() {
        catchUpOwed = false
    }

    /** There is still a debt to collect, it is not locked now, and the monitoring is connected: try again. In other cases, do nothing (the locked ones will wait until they are unlocked, and the unconnected ones will wait until they are connected, and they will be recovered at that time). */
    fun retry(locked: Boolean, connected: Boolean): List<Action> =
        if (catchUpOwed && !locked && !inLockedSpell && connected) listOf(catchUp()) else emptyList()
}
