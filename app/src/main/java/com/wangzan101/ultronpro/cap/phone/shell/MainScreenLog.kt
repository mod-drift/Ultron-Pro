package com.wangzan101.ultronpro.cap.phone.shell

/**
 * On the main screen (screen 0), the record of tasks that "popped to the top" is fed by the built-in assistant each time the task list is viewed ([[scan]).
 * Only the facts are recorded, not determined if the Agent action is caused (on the ULTRON-PRO side, see MainScreenSpill):
 * At the top of the main screen, a new task is recorded; Still the same task, but when the top page changed, I also recorded one ([Arrival.sameTask]).
 * Each strip shows which screen ([Arrival.from], previously never seen [NEW]), and recognizes the one who moved from another screen (takeover).
 * Pure logic, clock is provided by the caller.
 */
internal class MainScreenLog(private val keepMs: Long = KEEP_MS) {
    /** A task you see: [topActivity] is the full class name on its topmost page, and [standard] is the page of a regular app (not desktop, recent tasks, or assistant). */
    data class Task(
        val taskId: Int,
        val displayId: Int,
        val packageName: String?,
        val userId: Int,
        val topActivity: String?,
        val standard: Boolean = true,
    )

    data class Arrival(
        val taskId: Int,
        val packageName: String?,
        val userId: Int,
        val at: Long,
        val from: Int,
        val sameTask: Boolean,
        val standard: Boolean,
        val topActivity: String? = null,
    )

    private var top: Task? = null
    private var displays: Map<Int, Int> = emptyMap()
    private val arrivals = ArrayDeque<Arrival>()

    /**
     * Feed the task list ([tasks]: all tasks on the screen, sorted by recent use, in the same order as the system getTasks).
     * [record] When set to false, only the current state is recorded as the baseline, not the ones that appear (if you change during the period when you are not watching, you can't say exactly when).
     */
    fun scan(tasks: List<Task>, now: Long, record: Boolean) {
        val mainTop = tasks.firstOrNull { it.displayId == MAIN }
        val last = top
        if (record && mainTop != null && last != null) {
            when {
                mainTop.taskId != last.taskId -> add(mainTop, now, displays[mainTop.taskId] ?: NEW, sameTask = false)
                mainTop.topActivity != last.topActivity -> add(mainTop, now, MAIN, sameTask = true)
            }
        }
        top = mainTop
        displays = tasks.associate { it.taskId to it.displayId }
        while (arrivals.isNotEmpty() && now - arrivals.first().at > keepMs) arrivals.removeFirst()
    }

    private fun add(t: Task, now: Long, from: Int, sameTask: Boolean) {
        arrivals.addLast(Arrival(t.taskId, t.packageName, t.userId, now, from, sameTask, t.standard, t.topActivity))
    }

    /** Tasks at the top of the main screen at this moment; Haven't watched or have no tasks on the home screen with -1. */
    val topTaskId: Int get() = top?.taskId ?: -1

    /** [since] Records after (including) are listed in order of sequence. */
    fun since(since: Long): List<Arrival> = arrivals.filter { it.at >= since }

    /** On which screen was this task last seen? No longer at -1. */
    fun displayOf(taskId: Int): Int = displays[taskId] ?: -1

    companion object {
        const val MAIN = 0
        const val NEW = -1
        const val KEEP_MS = 60_000L
    }
}
