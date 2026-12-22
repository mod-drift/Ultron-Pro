package com.wangzan101.ultronpro.task

import kotlinx.coroutines.CompletableDeferred

/**
 * Cellular seating: "Choose cell phone operation" (see docs/design/specs/2026-11-28-phone-seats-design.md).
 * Chatting, checking web pages, and running the sandbox do not occupy seats; [take] when the task is touched for the first time and [release] at the end.
 *
 * - The number of seats is determined by [count]. Each time the seat is read, the occupied seats will not be grabbed when the setting is changed, but the released seats will not be replenished to the waiting people until the number of seats drops below the new upper limit.
 * - When full, queue on a first-come, first-served basis; when the waiting person is cancelled, he or she will be removed from the queue. If the seat has been given to it, it will be transferred to the next person and will not be swallowed up.
 * - All checks and changes are in `synchronized(this)`; onWait from [take] is called outside the lock (the caller will publish the interface status inside).
 */
class PhoneSeats(private val count: () -> Int) {
    private class Waiter(val owner: String) {
        val granted = CompletableDeferred<Unit>()
    }

    /** Arrange in order of occupancy. */
    private val holding = LinkedHashSet<String>()
    private val queue = ArrayDeque<Waiter>()

    /**
     * Take a seat for [owner]. If you already hold the seat, return directly; if there is an empty seat (and no one is in line), take it immediately;
     * Otherwise, call [onWait] once with the current holder (in order of occupancy), then suspend the queue, and return when it is your turn.
     */
    suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit) {
        val woken: List<Waiter>
        // If it is empty, it means that the seat has been obtained; otherwise, it means the waiters in the queue and the current holder.
        val queued: Pair<Waiter, List<String>>?
        synchronized(this) {
            if (owner in holding) return
            woken = fill()
            // fill may just let the same owner in line get a seat.
            queued = if (owner in holding) {
                null
            } else if (queue.isEmpty() && holding.size < count()) {
                holding += owner
                null
            } else {
                val waiter = Waiter(owner)
                queue.addLast(waiter)
                waiter to holding.toList()
            }
        }
        wake(woken)
        val (waiter, snapshot) = queued ?: return
        var got = false
        try {
            onWait(snapshot)
            waiter.granted.await()
            got = true
        } finally {
            if (!got) {
                // Canceled (or onWait dropped): Moved out of the team; released when the seat is given to it, and transferred to the next one.
                val next = synchronized(this) {
                    if (!queue.remove(waiter) && holding.remove(waiter.owner)) fill() else emptyList()
                }
                wake(next)
            }
        }
    }

    /** Release the seat (without holding or mistaking) of [owner] and leave the vacant seat on a first-come first-served basis to the waiter. */
    fun release(owner: String) {
        val woken = synchronized(this) {
            if (holding.remove(owner)) fill() else emptyList()
        }
        wake(woken)
    }

    fun holders(): List<String> = synchronized(this) { holding.toList() }

    fun waiting(): List<String> = synchronized(this) { queue.map { it.owner } }

    fun holds(owner: String): Boolean = synchronized(this) { owner in holding }

    /** Record the empty seats in the lock to the waiters in queue order, and return those to be awakened; the awakening is done outside the lock. */
    private fun fill(): List<Waiter> {
        val woken = mutableListOf<Waiter>()
        while (queue.isNotEmpty()) {
            val head = queue.first()
            // The same owner has been held no longer occupied by one more, and is released directly.
            if (head.owner !in holding) {
                if (holding.size >= count()) break
                holding += head.owner
            }
            queue.removeFirst()
            woken += head
        }
        return woken
    }

    private fun wake(woken: List<Waiter>) {
        woken.forEach { it.granted.complete(Unit) }
    }
}
