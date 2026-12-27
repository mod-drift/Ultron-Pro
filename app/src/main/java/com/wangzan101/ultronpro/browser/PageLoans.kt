package com.wangzan101.ultronpro.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The browser page is being viewed to lend to the task (the user asks ULTRON-PRO on this page): the user asks, and first "agrees to lend" to that conversation ([offer]);
 * When the task for that dialogue starts, you retrieve it ([[claim]). Once you get it, this tag becomes the current webpage tag of the task, and one side of the task is connected to ([[bind]).
 * Only one copy is checked out at the same time (only one visible page). Life and death still belong to the browser page:
 * - Task end ([end]): Return the page, leaving it in front of the user;
 * - Visible tags changed ([swapped], pop-up windows opened or closed on the page): the borrowed ones were replaced with the visible ones;
 * - User closes page ([closing]): The page is handed over to a task and used again (once the browser page is accepted, it is not destroyed); if it cannot be accepted, the browser page closes it;
 * - User touches the page ([touched]): Inform the task (task pauses accordingly).
 * The quest side is shown [Borrower]. [T] is a tag (WebTab in the interface), test it is something else. Only called on the main thread.
 */
class PageLoans<T : Any> {
    /** Tasks to be done on the task side of the tag borrowed. */
    interface Borrower<T : Any> {
        /** Use it as the current tag (borrow in). Cannot borrow and returns false. */
        fun take(tab: T): Boolean
        /** Return it (no longer use it). */
        fun giveBack(tab: T)
        /** The borrowed one was replaced with [next]. */
        fun swap(prev: T, next: T)
        /** When the user closes the page: accept [tab] as their own tag and continue using it; Returns false if not accepted. */
        fun adopt(tab: T): Boolean
        /** The user touched this page with their own hands. */
        fun touched()
    }

    /** A loaned copy: Tasks running [runKey] in dialogue [conversationId] are borrowed by [[tab]; [touches] The user touched it a few times during the lending period. */
    class Loan<T : Any> internal constructor(val conversationId: String, val runKey: String, tab: T) {
        var tab: T = tab
            internal set
        var touches: Int = 0
            internal set
        internal var borrower: Borrower<T>? = null
    }

    private var offered: String? = null
    private var loan: Loan<T>? = null

    private val _lentTo = MutableStateFlow<String?>(null)
    /** At this moment, through the conversation on the page; If not lent out, it is null. */
    val lentTo: StateFlow<String?> = _lentTo.asStateFlow()

    /** The portion lent out at this moment; Not null. */
    val current: Loan<T>? get() = loan

    /** The user asks on the page and agrees to lend the next task to the conversation [conversationId] (replacing the previously promised one). */
    fun offer(conversationId: String) {
        offered = conversationId
    }

    /** The promised conversation that hasn't been taken yet. */
    val offeredTo: String? get() = offered

    /** The page is gone, and the promised one is void. */
    fun withdraw() {
        offered = null
    }

    /**
     * Dialogue [conversationId] task [[runKey] to retrieve at the start: Promised to give this dialogue, now visible page [[tab], not lent to anyone else, then lent it,
     * Promised items are used up accordingly; Otherwise, it is null.
     */
    fun claim(conversationId: String, runKey: String, tab: T?): Loan<T>? {
        if (offered != conversationId || tab == null || loan != null) return null
        offered = null
        return Loan(conversationId, runKey, tab).also {
            loan = it
            _lentTo.value = conversationId
        }
    }

    /**
     * The task side is ready: connect [borrower] and borrow the current tag. Returns false when the borrowed item has been withdrawn (the page was closed before this), or if borrowing cannot be made,
     * The portion that couldn't be borrowed was thus voided.
     */
    fun bind(l: Loan<T>, borrower: Borrower<T>): Boolean {
        if (loan !== l) return false
        if (!borrower.take(l.tab)) {
            clear()
            return false
        }
        l.borrower = borrower
        return true
    }

    /** Task [runKey] end: Return what you borrowed. It's not that it borrows and remains untouched. */
    fun end(runKey: String) {
        val l = loan?.takeIf { it.runKey == runKey } ?: return
        clear()
        l.borrower?.giveBack(l.tab)
    }

    /** The visible tag has been changed from [prev] to [next]: when borrowing [prev], follow the change. */
    fun swapped(prev: T, next: T) {
        val l = loan?.takeIf { it.tab == prev } ?: return
        l.tab = next
        l.borrower?.swap(prev, next)
    }

    /**
     * The browser page should close the tag [tab]: if it accepts the task, it returns true (the caller will neither destroy nor care about it); otherwise, it returns false.
     * Whether to accept or not, this portion is over; Promises that haven't been taken yet are also void.
     */
    fun closing(tab: T): Boolean {
        offered = null
        val l = loan?.takeIf { it.tab == tab } ?: return false
        clear()
        val b = l.borrower ?: return false
        if (b.adopt(tab)) return true
        b.giveBack(tab)
        return false
    }

    /** Users personally touch visible tags [tab]: Knowing through its task. */
    fun touched(tab: T) {
        val l = loan?.takeIf { it.tab == tab } ?: return
        l.touches++
        l.borrower?.touched()
    }

    private fun clear() {
        loan = null
        _lentTo.value = null
    }
}
