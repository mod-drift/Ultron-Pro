package com.wangzan101.ultronpro.core.frontdesk

/** One of the missions that the reception desk sent: [words] was the original user of the single-time dispatch, [at] was the single-time dispatch. */
data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

/** The tasks assigned by the front desk in this dialogue are in order of dispatch; see it to prevent duplicate orders and check task numbers. Thread safe. */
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

    /** [since] and the latest one sent after that with the same original words (ignoring the leading and trailing blanks); if not, it is null. */
    @Synchronized
    fun find(words: String, since: Long): DeskTaskEntry? {
        val key = words.trim()
        return entries.lastOrNull { it.at >= since && it.words.trim() == key }
    }
}
