package com.wangzan101.ultronpro.core.frontdesk

/** A task sent out by the front desk: [words] is the user's original words during assignment, [at] is the assignment moment. */
data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

/** The tasks assigned by the front desk in this conversation are assigned in the order of the orders; Prevent duplicate dispatching and verify task numbers—all look at it. Thread safety. */
class DeskLedger {
    private val entries = mutableListOf<DeskTaskEntry>()

    @Synchronized
    fun add(entry: DeskTaskEntry) {
        entries += entry
    }

    @Synchronized
    fun all(): List<DeskTaskEntry> = entries.toList()

    @Synchronized
    fun get(taskId: String): DeskTaskEntry? = entries.firstOrNull { it.taskId == taskId }

    /** [since] and the most recent item sent afterward, with the same original text (ignoring blank at the beginning and end); Null when not available. */
    @Synchronized
    fun find(words: String, since: Long): DeskTaskEntry? {
        val key = words.trim()
        return entries.lastOrNull { it.at >= since && it.words.trim() == key }
    }
}
