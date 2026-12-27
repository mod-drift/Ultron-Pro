package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.miniapp.PageValues

/** Cross-session task summary search: filter by keyword, App package name, and time range, returning the most relevant items (newest first). */
class TaskMemoryIndex(private val items: List<TaskMemory>) {

    /** One item in the first-level index: title, time, app/website used, one-sentence conclusion, and number of steps, without providing the original step. */
    data class Hit(
        val id: String,
        val goal: String,
        val conclusion: String,
        val apps: List<String>,
        val sites: List<String>,
        val createdAt: Long,
        val steps: Int,
    )

    /** [query] Find in the Goal, Conclusion, and Step tabs (empty = unfiltered); [app] Filter by package name; [since] As long as it is after (inclusive). */
    fun search(query: String, app: String?, since: Long?, limit: Int): List<TaskMemory> {
        val q = PageValues.plain(query).trim()
        val appKey = app?.trim()?.takeIf { it.isNotEmpty() }
        return items.asSequence()
            .filter { since == null || it.createdAt >= since }
            .filter { appKey == null || it.apps.contains(appKey) }
            .filter {
                q.isEmpty() || PageValues.plain(it.goal).contains(q, ignoreCase = true) ||
                    it.conclusion.contains(q, ignoreCase = true) ||
                    it.steps.any { s -> s.label.contains(q, ignoreCase = true) }
            }
            .sortedByDescending { it.createdAt }
            .take(limit)
            .toList()
    }

    companion object {
        fun hit(m: TaskMemory): Hit =
            Hit(m.id, m.goal, m.conclusion, m.apps, m.sites, m.createdAt, m.steps.size)
    }
}
