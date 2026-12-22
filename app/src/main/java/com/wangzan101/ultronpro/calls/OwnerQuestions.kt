package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.frontdesk.DeskNotifier
import java.util.UUID

/**
 * For requests that have not been answered on the phone, a copy of the entire process: the question is written into the conversation to which the call belongs (if any), and the owner writes the next sentence in the conversation or replies in the notification.
 * The question that comes first will be cleared immediately. Answers are also recorded in the conversation and kept for future reference. Calls that do not belong to a conversation can only be answered from notifications.
 * When writing a session, use the one line written back by the front desk ([DeskNotifier.STATUS]), which is a normal reply in the session.
 */
class OwnerQuestions(
    private val write: (conversationId: String, turn: Turn) -> Unit,
    private val askedLine: (question: String, notified: Boolean) -> String,
    private val answeredLine: () -> String,
    private val withdrawnLine: () -> String,
) {
    class Handle(val token: String, val conversationId: String?, val question: String)

    private class Entry(val handle: Handle, val onAnswer: (String) -> Unit)

    private val open = LinkedHashMap<String, Entry>()

    /** Register a question; [notified] is false, which means the notification cannot be sent, and the line in the session will remind you to open it. */
    fun open(conversationId: String?, question: String, notified: Boolean, onAnswer: (String) -> Unit): Handle {
        val handle = Handle(UUID.randomUUID().toString(), conversationId, question)
        synchronized(open) { open[handle.token] = Entry(handle, onAnswer) }
        conversationId?.let { write(it, Turn(userText = "", outcome = askedLine(question, notified), status = DeskNotifier.STATUS)) }
        return handle
    }

    /** The question that has not been answered yet; has been answered or withdrawn is null. */
    fun question(token: String): String? = synchronized(open) { open[token]?.handle?.question }

    /** Replied in the notification; if it is not correct (replied, withdrawn) or empty reply returns false. */
    fun answer(token: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) { open.remove(token) } ?: return false
        deliver(entry, reply)
        return true
    }

    /** In the session [conversationId], the user posted a sentence: If there is a question waiting there, even if it is answered (the one asked recently), it will return true; otherwise, it will be false, and it will be processed as usual. */
    fun answerIn(conversationId: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) {
            open.values.lastOrNull { it.handle.conversationId == conversationId }?.also { open.remove(it.handle.token) }
        } ?: return false
        deliver(entry, reply)
        return true
    }

    /** Quietly removed (used when changing to a new question: the line of the new question has been written into the conversation). */
    fun cancel(token: String) {
        synchronized(open) { open.remove(token) }
    }

    /**
     * The phone was hung up and the question was still pending: withdraw and add a line "repeated" to the session to which the owner was assigned, so that the problem was not returned to the house, but that the owner was not waiting for someone to come back
     * If you are late, there will also be context (then any typing in the conversation will be handed over to the front desk as usual). Those that have been replied or withdrawn will not be written again.
     */
    fun withdraw(token: String) {
        val entry = synchronized(open) { open.remove(token) } ?: return
        entry.handle.conversationId?.let { write(it, Turn(userText = "", outcome = withdrawnLine(), status = DeskNotifier.STATUS)) }
    }

    private fun deliver(entry: Entry, reply: String) {
        entry.handle.conversationId?.let { write(it, Turn(userText = reply, outcome = answeredLine(), status = DeskNotifier.STATUS)) }
        entry.onAnswer(reply)
    }
}
