package com.wangzan101.ultronpro.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The page on the browser page that you see is lent to the task (the user asks ULTRON-PRO on this page): The user asks first, "A Promise to loan" to the conversation ([offer]);
 * Get the dialogue task when it starts ([claim]). After getting it, this label will be the current web page label of the task, and connect it to the task side ([bind]).
 * Only one copy can be borrowed at the same time (only one page is visible). Life and death still belong to the browser page:
 * - Task end ([end]): Return, the page remains in front of the user;
 * - The visible label is changed ([swapped], the pop-up window when the page is opened or closed): the borrowed one is replaced with the visible one;
 * - The user closes the page ([closing]): the page is handed over to the task and then used (the browser page will not be destroyed after it is accepted), and the browser page will be closed when it cannot be accepted;
 * - The user touched the page ([touched]): Tell the task (the task is paused accordingly).
 * See [Borrower] on the mission side. [T] is the label (WebTab in the interface), change it to something else for testing. Only called on the main thread.
 */
class PageLoans<T : Any> {
    /** What to do on the task side of the borrowed label. */
    interface Borrower<T : Any> {
        /** Used as the current label (borrowed). Returns false if borrowing is not possible. */
        fun take(tab: T): Boolean
        /** Return it (no longer use it). */
        fun giveBack(tab: T)
        /** The borrowed one was replaced with [next]. */
        fun swap(prev: T, next: T)
        /** The user has closed the page: close [tab] and use it as its own label; if it cannot be closed, it returns false. */
        fun adopt(tab: T): Boolean
        /** The user touched this page with their own hands. */
        fun touched()
    }

    /** A loaned copy: The task of running [runKey] in the conversation [conversationId] is through [tab]; [touches] refers to how many times the user touched it during the loan period. */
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
    /** The dialog currently borrowing the page; if not borrowed, it is null. */
    val lentTo: StateFlow<String?> = _lentTo.asStateFlow()

    /** The share lent out at this moment; if not, it is null. */
    val current: Loan<T>? get() = loan

    /** The next task the user asked on the page, agrees to lend to conversation [conversationId] (replacing the previously agreed one). */
    fun offer(conversationId: String) {
        offered = conversationId
    }

    /** The conversation that was promised but has not been taken away. */
    val offeredTo: String? get() = offered

    /** The page is gone, and what was promised is invalid. */
    fun withdraw() {
        offered = null
    }

    /**
     * The task [runKey] of the conversation [conversationId] is picked up when the run starts: Lend out when you have promised to this conversation, there is a visible page [tab] at the moment, and you have not lent it to others.
     * The promised one is used; otherwise it is null.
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
     * The task side is ready: connect [borrower] and borrow the current tag into it. Returns false if the loan has been taken back (the page was closed before), or if the loan cannot be borrowed,
     * The portion that cannot be borrowed will be invalidated.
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

    /** Task [runKey] ends: borrowed and returned. It’s not that it can’t be borrowed. */
    fun end(runKey: String) {
        val l = loan?.takeIf { it.runKey == runKey } ?: return
        clear()
        l.borrower?.giveBack(l.tab)
    }

    /** The visible label is changed from [prev] to [next]: it will be changed when [prev] is borrowed. */
    fun swapped(prev: T, next: T) {
        val l = loan?.takeIf { it.tab == prev } ?: return
        l.tab = next
        l.borrower?.swap(prev, next)
    }

    /**
     * If the browser page wants to close the tab [tab]: it will return true if its task is accepted (the caller will no longer destroy it and no longer care about it), otherwise false.
     * Regardless of whether it is collected or not, this one is over; anything promised but not taken away is also invalid.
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

    /** The user touched the visible label [tab] with his own hands: he knew it through its task. */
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
