package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The model says, "What about the end of the mission?" for this mission, "App": "keep" or "close" with a message.
 * If it is not marked, the default is: stay in the background, and turn off the sound when it is finished (executed by the phone side at the end of the task). If the same App is marked again, the last time it will be marked shall prevail.
 * [userId] is null, it is the original copy; write the user number in the other copy (clone, work information).
 */
class AfterTaskMarks {
    data class Mark(val packageName: String, val userId: Int?, val keep: Boolean, val reason: String) {
        /** The key agreed with the side of the mobile phone: the original copy is the package name, and the other copy is package name@user. */
        val key: String get() = key(packageName, userId)
    }

    private val marks = LinkedHashMap<String, Mark>()

    /** Write down an item; return the item before this App (no null). */
    @Synchronized
    fun mark(packageName: String, userId: Int?, keep: Boolean, reason: String): Mark? {
        val m = Mark(packageName, userId, keep, reason)
        return marks.remove(m.key).also { marks[m.key] = m }
    }

    @Synchronized
    fun all(): List<Mark> = marks.values.toList()

    fun keepKeys(): List<String> = all().filter { it.keep }.map { it.key }
    fun closeKeys(): List<String> = all().filter { !it.keep }.map { it.key }

    companion object {
        fun key(packageName: String, userId: Int?): String = if (userId == null) packageName else "$packageName@$userId"
    }
}
