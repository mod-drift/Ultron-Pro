package com.wangzan101.ultronpro.cap.web

/**
 * The maximum number of web tags shared by all tasks in a process (up to [max] globally): Each task has one tag pool, and each pool is added as [Member].
 * "Recently used" uses the same clock here, and across missions, you can see who hasn't used it the longest. All member methods are elevated to the main thread.
 */
class TabBudget(val max: Int = DEFAULT_MAX) {
    interface Member {
        fun tabCount(): Int
        /** The tag that has been unused for the longest and can be closed (number, the most recent moment used); Locked (in process) and [except] do not count. Not null. */
        fun oldestSpare(except: String?): Pair<String, Long>?
        /** Because the global limit is disabled (triggering the "limit" event). */
        fun evictForBudget(tabId: String)
    }

    private val members = mutableListOf<Member>()
    private var clock = 0L

    @Synchronized fun tick(): Long = ++clock

    @Synchronized fun join(m: Member) {
        if (members.none { it === m }) members += m
    }

    @Synchronized fun leave(m: Member) {
        members.removeAll { it === m }
    }

    fun total(): Int = snapshot().sumOf { it.tabCount() }

    fun full(): Boolean = total() >= max

    /** Turn off the tag in all tasks that you haven't used for the longest and can be closed; Returns false with no closures. */
    fun evictOldest(except: String?): Boolean {
        val victim = snapshot().mapNotNull { m -> m.oldestSpare(except)?.let { m to it } }.minByOrNull { it.second.second } ?: return false
        victim.first.evictForBudget(victim.second.first)
        return true
    }

    @Synchronized private fun snapshot() = members.toList()

    companion object {
        const val DEFAULT_MAX = 8
    }
}
