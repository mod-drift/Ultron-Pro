package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The model sets the "What to do when the task ends" for the app in this task: keep it or close it, with a reason.
 * If not marked, set default: stay in the background; turn off the audio when it ends (done by the phone side at the end of the task). The same app is marked again, with the last time being the final time.
 * [userId] means null is the original part; The other (alternate account, job profile) contains the user's ID.
 */
class AfterTaskMarks {
    data class Mark(val packageName: String, val userId: Int?, val keep: Boolean, val reason: String) {
        /** The agreed key on the phone side: the original one is the package name, the other is the package name @ user. */
        val key: String get() = key(packageName, userId)
    }

    private val marks = LinkedHashMap<String, Mark>()

    /** Write down one thing; Returns the previous entry of this app (not null). */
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
