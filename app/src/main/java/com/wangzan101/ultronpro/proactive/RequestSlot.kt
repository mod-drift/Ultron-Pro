package com.wangzan101.ultronpro.proactive

/**
 * The "request bit" shared by judgment and induction: the backend request for the active capability is sent only once at a time.
 *
 * If both sides manage their own in-transit requests, when the time comes, each will send one at the same time: one extra connection, and the budget is checked separately. So whoever wants to post should first look at this position
 * Is it being occupied by the other party, and if you hold on, you wait; After the other party finishes sending (or is canceled), they will call the waiting person to watch again ([wakeOthers])—no other items will come to call.
 * No Grabbing: Posts that are already being sent will be sent out until they are all gone. After a request is sent, who gets the turn: priority (reminders are visible to the user)—after sending it, check if you still have it
 * What needs to be published is called induction; After summarizing and posting, first call judgment, then look at yourself. If both sides arrive at the point simultaneously when the seats are empty, the first to see the first player is the one who wins; there is no other line in order.
 *
 * Not thread-safe: all used on the ProactiveRuntime serial coroutine. When each side is used independently (for testing or only opening one side), each side has its own position, unrelated to each other.
 */
internal class RequestSlot {
    private var holder: Any? = null
    private val wakers = LinkedHashMap<Any, () -> Unit>()

    /** The seat was taken by someone else. */
    fun heldByOther(who: Any): Boolean = holder != null && holder !== who

    fun take(who: Any) {
        check(!heldByOther(who)) { "another background request is in flight" }
        holder = who
    }

    /** Let go (not hold it for yourself). */
    fun release(who: Any) {
        if (holder === who) holder = null
    }

    /** [wake]: After someone releases their seat, they call [who] to look again. */
    fun listen(who: Any, wake: () -> Unit) {
        wakers[who] = wake
    }

    fun unlisten(who: Any) {
        wakers.remove(who)
    }

    /** Tell everyone waiting except [who] to watch it again. */
    fun wakeOthers(who: Any) {
        wakers.filterKeys { it !== who }.values.toList().forEach { it() }
    }
}
