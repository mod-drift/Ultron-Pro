package com.wangzan101.ultronpro.core.run.record

/**
 * How many tokens are used in each round of a conversation, calculated by the summary of each round's operation ([RunMetrics]), the caliber matches the line at the top of the "View Process"
 * ([RunMetrics.tokens]: the input plus output of each reply report in the main loop).
 *
 * [missing] refers to rounds that weren't fully counted: summary not yet written, so old it was cleared out (only keeping the most recent [RunMetricsStore.DEFAULT_KEEP]),
 * Or the reply service provider did not report usage; At this point, the interface says "at least" and does not estimate.
 */
data class ConversationTokens(val tokens: Long, val turns: Int, val missing: Int) {
    val partial: Boolean get() = missing > 0

    companion object {
        /** One round of tokens; If there is no summary or none reported (all 0s), it is null, and the interface does not display "0 Token." */
        fun turn(m: RunMetrics?, includeSideCalls: Boolean = false): Long? {
            m ?: return null
            val input = m.allInputTokens
            val output = m.allOutputTokens
            val tokens = if (includeSideCalls && input != null && output != null) input + output else m.tokens
            return tokens.takeIf { it > 0 }
        }

        /** [runIds] refers to the rounds in this dialogue that have already ended (each one counts only once); If there is no number, it is null and the interface does not display. */
        fun of(runIds: List<String>, metrics: Map<String, RunMetrics>): ConversationTokens? {
            val ids = runIds.distinct()
            var sum = 0L
            var missing = 0
            for (id in ids) {
                val m = metrics[id]
                if (m == null) { missing++; continue }
                sum += m.tokens
                if (m.callsWithoutUsage > 0) missing++
            }
            if (sum <= 0) return null
            return ConversationTokens(sum, ids.size, missing)
        }
    }
}
