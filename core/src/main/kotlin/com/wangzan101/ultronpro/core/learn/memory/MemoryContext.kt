package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.model.TokenEstimate

/** [message] means null means there are no memories to carry this time; [usedIds] is the actual entry listed in the block, in the same order as the list. */
data class MemoryBlock(val message: String?, val usedIds: List<String>)

/**
 * Memory block for each task: a user message placed after the conversation and before the original task text.
 *
 * Two feeding methods:
 * - [Mode.Relevant]: Pinned + over-threshold search results (approved practices are listed separately and capped), total length constrained by [MAX_TOKENS]. The old practice with many memories.
 * - [[Mode.Full]: One no-o-o-all (method still subject to [MAX_PROCEDURES]), total length is subject to [FULL_MAX_TOKENS].
 *
 * The default product is [Mode.Auto]: if the total memory does not exceed [FULL_MAX_TOKENS], all are injected (the method is given as well), and only after exceeding the limit is the search is returned.
 * Memories are already limited (dozens of entries, thousands of words), and current model contexts often reach hundreds of thousands; Full injection ensures no leakage,
 * The prefix is fixed, and hitting the context cache is cheaper than "the results are different each time."
 * But once memory grows to tens of thousands of words, cramming everything will consume all the context, so I keep searching as a fallback option.
 */
object MemoryContext {
    const val MAX_TOKENS = 800
    /** Total maximum amount of full injection; If exceeded, it means the search should be returned (see [Mode.Auto]). */
    const val FULL_MAX_TOKENS = 4_000
    /** When the context window is large, full injection can allow for more; The minimum is still [FULL_MAX_TOKENS], and the maximum is [FULL_CAP_TOKENS]. */
    const val FULL_CAP_TOKENS = 32_000

    /** The upper limit of full injection follows the main model window: 1/16 of the window, sandwiched between [FULL_MAX_TOKENS] and [[FULL_CAP_TOKENS]; Window unknown (≤0) is the minimum value. */
    fun fullBudget(contextTokens: Int?): Int =
        ((contextTokens ?: 0) / 16).coerceIn(FULL_MAX_TOKENS, FULL_CAP_TOKENS)
    const val MAX_PINNED = 5
    const val MAX_RELEVANT = 8
    const val MAX_PROCEDURES = 3
    const val MIN_SCORE = 0.5

    /** [Relevant]: Only pinned and searched; [Full]: Full amount (discard the oldest item when budget is exceeded); [Auto]: Fully measure if possible; otherwise, return [Relevant]. */
    enum class Mode { Relevant, Full, Auto }

    private const val FACTS_HEADER = "Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):"
    const val INFERRED = "inferred"
    private const val INFERRED_MARK = " (your own earlier inference, saved at the user's request; the user did not say this)"
    private const val PROCEDURES_HEADER = "Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):"

    /**
     * [rewrite]: The old tool name mentioned in the method is replaced with the current one (see LegacyNames.rewrite); Default as is.
     * [mode] By default, the old search behavior is maintained; Explicitly pass the product path (AgentLoop) [Mode.Auto].
     */
    fun build(
        items: List<MemoryItem>,
        goal: String,
        lastUserTurn: String?,
        rewrite: (String) -> String = { it },
        mode: Mode = Mode.Relevant,
        /** Main model context window (token); The upper limit for full injection is determined by [fullBudget]. */
        contextTokens: Int? = null,
    ): MemoryBlock {
        val fullMax = fullBudget(contextTokens)
        val active = items.filter { it.status == MemoryStatus.active }
        if (active.isEmpty()) return MemoryBlock(null, emptyList())
        if (mode == Mode.Full) full(active, rewrite, fullMax)?.let { return it }
        // Auto: If it can fit, give it everything without missing a single item; If it can't fit (I already have a lot of memories), I revert it to the search, without forcing tens of thousands of words into the context
        if (mode == Mode.Auto) fullIfFits(active, rewrite, fullMax)?.let { return it }

        val query = listOfNotNull(goal, lastUserTurn).joinToString("\n")
        val ranked = MemoryIndex(active).search(query, limit = active.size)
        val score = ranked.associate { it.first.id to it.second }

        // The upper limit of the method also includes pinned items
        var procedures = 0
        fun procedureFits(m: MemoryItem) = m.kind != MemoryKind.procedure || procedures < MAX_PROCEDURES

        val pinned = mutableListOf<MemoryItem>()
        for (m in active.filter { it.pinned }
            .sortedWith(compareByDescending<MemoryItem> { score[it.id] ?: 0.0 }.thenByDescending { it.updatedAt })) {
            if (pinned.size == MAX_PINNED) break
            if (!procedureFits(m)) continue
            if (m.kind == MemoryKind.procedure) procedures++
            pinned += m
        }
        val relevant = mutableListOf<MemoryItem>()
        for ((item, s) in ranked) {
            if (s < MIN_SCORE || relevant.size == MAX_RELEVANT) break
            if (item.pinned || !procedureFits(item)) continue
            if (item.kind == MemoryKind.procedure) procedures++
            relevant += item
        }

        // Retention priority from highest to lowest: top (by score) first, relevance (by score) last; Excess length is removed from the end
        val keep = (pinned + relevant).toMutableList()
        while (keep.isNotEmpty()) {
            val (message, ids) = render(keep, rewrite)
            if (TokenEstimate.of(message) <= MAX_TOKENS) return MemoryBlock(message, ids)
            keep.removeAt(keep.lastIndex)
        }
        return MemoryBlock(null, emptyList())
    }

    /**
     * Full volume: pinned items come first, others are listed in reverse order of update time; Maximum [MAX_PROCEDURES] methods.
     * When exceeding [FULL_MAX_TOKENS], first discard the oldest regular entry, then add the method; If all are lost, it returns null (handed over to retrieval).
     */
    private fun full(active: List<MemoryItem>, rewrite: (String) -> String, max: Int): MemoryBlock? {
        val (allFacts, allProcedures) = ordered(active)
        val facts = allFacts.toMutableList()
        val procedures = allProcedures.toMutableList()
        while (facts.isNotEmpty() || procedures.isNotEmpty()) {
            val (message, ids) = render(facts + procedures, rewrite)
            if (TokenEstimate.of(message) <= max) return MemoryBlock(message, ids)
            if (facts.isNotEmpty()) facts.removeAt(facts.lastIndex) else procedures.removeAt(procedures.lastIndex)
        }
        return null
    }

    /**
     * Only when it can fit can it be fully loaded; Cannot load returns null, retrieved by the caller.
     * The method is also thorough: if you cut the first few items based on update time, the one related to this quest will be lost (truncation is only done in search based on relevance).
     */
    private fun fullIfFits(active: List<MemoryItem>, rewrite: (String) -> String, max: Int): MemoryBlock? {
        val (facts, procedures) = ordered(active, maxProcedures = Int.MAX_VALUE)
        val (message, ids) = render(facts + procedures, rewrite)
        return if (TokenEstimate.of(message) <= max) MemoryBlock(message, ids) else null
    }

    private fun ordered(active: List<MemoryItem>, maxProcedures: Int = MAX_PROCEDURES): Pair<List<MemoryItem>, List<MemoryItem>> {
        val sorted = active.sortedWith(compareByDescending<MemoryItem> { it.pinned }.thenByDescending { it.updatedAt })
        return sorted.filter { it.kind != MemoryKind.procedure } to
            sorted.filter { it.kind == MemoryKind.procedure }.take(maxProcedures)
    }

    private fun render(items: List<MemoryItem>, rewrite: (String) -> String): Pair<String, List<String>> {
        val (procedures, facts) = items.partition { it.kind == MemoryKind.procedure }
        val sections = listOf(FACTS_HEADER to facts, PROCEDURES_HEADER to procedures).filter { it.second.isNotEmpty() }
        val message = sections.joinToString("\n\n") { (header, list) ->
            header + "\n" + list.withIndex().joinToString("\n") { (i, m) ->
                "${i + 1}. ${if (m.kind == MemoryKind.procedure) rewrite(m.content) else m.content}" +
                    // The few points ULTRON-PRO summarized themselves weren't just from the user: the title of this section says 'User told you,' and each item is marked one by one
                    if (m.source.type == INFERRED) INFERRED_MARK else ""
            }
        }
        return message to (facts + procedures).map { it.id }
    }
}
