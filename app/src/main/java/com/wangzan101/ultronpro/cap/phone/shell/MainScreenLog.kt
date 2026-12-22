package com.wangzan101.ultronpro.cap.phone.shell

/**
 * The recording of the "flow to top" task on the main screen (0 screen) is given to the embedded assistant every time he looks at the list of tasks ([scan]).
 * Just remember the facts and do not judge whether the Agent action was caused by it (that on the side of ULTRON-PRO, see MainScreenSpill):
 * If a task is changed at the top of the main screen, an entry will be recorded; it is still the same task, but the top page of the home screen will be changed and an entry will be recorded ([Arrival.sameTask]).
 * On each strip, which screen this task was last seen on ([Arrival.from], [NEW] if you have not seen it before) will be recognized accordingly if it has been moved from other screens (takeover).
 * Pure logic, the clock is given by the caller.
 */
internal class MainScreenLog(private val keepMs: Long = KEEP_MS) {
    /** A task you see: [topActivity] is the complete class name of its top page, [standard] is the page of a normal App (not the desktop, recent tasks, assistants, etc.). */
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
     * Feed the task list once ([tasks]: all tasks on the screen, sorted by recent use, in the same order as the system getTasks).
     * When [record] is false, only the current appearance is recorded, and the appearance is not recorded (it was changed during the period when I was not watching, I can’t tell when).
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

    /** The topmost task on the home screen at the moment; -1 if it has not been seen or there is no task on the home screen. */
    val topTaskId: Int get() = top?.taskId ?: -1

    /** Records after [since] (inclusive) are arranged in order. */
    fun since(since: Long): List<Arrival> = arrivals.filter { it.at >= since }

    /** On which screen this task was last seen; -1 when it is no longer visible. */
    fun displayOf(taskId: Int): Int = displays[taskId] ?: -1

    companion object {
        const val MAIN = 0
        const val NEW = -1
        const val KEEP_MS = 60_000L
    }
}
