package com.wangzan101.ultronpro.core.eval

/** Grouping for parallel evaluation: problems in the same group run simultaneously. */
object EvalPairing {
    /**
     * Greed by question order: each group starts with the first question that hasn't been split yet, then finds the apps used and the questions that do not overlap with the group, until the problem is full [n].
     * The same app cannot be on two screens simultaneously, so the app has overlapping questions in different groups; If you don't write `apps`, you don't know what you'll use, so set it separately.
     */
    fun groups(tasks: List<EvalTask>, n: Int): List<List<EvalTask>> {
        val left = tasks.toMutableList()
        val out = mutableListOf<List<EvalTask>>()
        while (left.isNotEmpty()) {
            val first = left.removeAt(0)
            val group = mutableListOf(first)
            if (first.apps.isNotEmpty()) {
                val used = first.apps.toMutableSet()
                val it = left.iterator()
                while (group.size < n && it.hasNext()) {
                    val t = it.next()
                    if (t.apps.isEmpty() || t.apps.any { a -> a in used }) continue
                    group += t
                    used += t.apps
                    it.remove()
                }
            }
            out += group
        }
        return out
    }
}
