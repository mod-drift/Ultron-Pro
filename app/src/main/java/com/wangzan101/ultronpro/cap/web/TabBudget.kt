package com.wangzan101.ultronpro.cap.web

/**
 * The upper limit of web page tags shared by all tasks in the process (up to [max] globally): each task has a tag pool, and each pool is added as [Member].
 * The same clock that you recently used is more useless than the longest mission you've ever had. The members' methods are on the main line.
 */
class TabBudget(val max: Int = DEFAULT_MAX) {
    interface Member {
        fun tabCount(): Int
        /** The tag that has been unused for the longest time and can be closed (number, last used time); locked (under takeover) and [except] are not counted. None is null. */
        fun oldestSpare(except: String?): Pair<String, Long>?
        /** The government has been trying to stop the government’s efforts to stop the government’s policy of banning the government’s policy of banning the government. */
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

    /** Close the tab that has been unused for the longest time among all tasks and can be closed; if there is no one that can be closed, false is returned. */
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
