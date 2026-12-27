package com.wangzan101.ultronpro.core.agent

/**
 * Compression accounting for a model: Has this task been changed to severe compression (the model has reported being extremely long), how many steps were folded last time, and what force was used?
 * Each model has one copy; the compression of lightweight models does not affect the main model.
 */
internal data class CompactionState(val aggressive: Boolean = false, val lastFolded: Int = 0, val lastAggressive: Boolean = false)

/** Compression timing: When to record a compression event, and if the context is too long, whether to press it even harder before posting. Pure function. */
internal object CompactionPolicy {
    /** This time, the release folded [folded] steps. Accounting after returning, and whether to record a compression event (only when the number of steps or force of the fold changes). */
    fun sent(s: CompactionState, folded: Int): Pair<CompactionState, Boolean> {
        val report = folded > 0 && (folded != s.lastFolded || s.aggressive != s.lastAggressive)
        return s.copy(lastFolded = folded, lastAggressive = s.aggressive) to report
    }

    /**
     * Model report context is excessively long. Each overlength is resent only once: [retried] is true (this call has already been resent due to overlength), then no more reposting;
     * Otherwise, [shrinks] will be re-pressed from the full history, and the new issue will be reissued later than the first release (if the last time is heavily pressed and the history is longer, it counts). After that, everything is compressed intensively.
     */
    fun overflow(s: CompactionState, retried: Boolean, shrinks: () -> Boolean): Pair<CompactionState, Boolean> =
        s.copy(aggressive = true) to (!retried && shrinks())
}
