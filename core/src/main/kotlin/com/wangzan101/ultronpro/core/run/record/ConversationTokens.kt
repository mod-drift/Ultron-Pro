package com.wangzan101.ultronpro.core.run.record

/**
 * How much token is used in a conversation, calculated by the run-out of each round, with the same calibre as the line on the "view process" top
 * ([RunMetrics.tokens]: The input and output reported each time by the main loop).
 *
 * [missing] is an incomplete round: the summary has not been written yet and is so old that it has been cleared (only the most recent [RunMetricsStore.DEFAULT_KEEP] copy remains),
 * The response service, if any, does not report; the interface is written at least, and is not estimated.
 */
data class ConversationTokens(val tokens: Long, val turns: Int, val missing: Int) {
    val partial: Boolean get() = missing > 0

    companion object {
        /** token; no summary, or one, all 0, null, not "0 Token". */
        fun turn(m: RunMetrics?, includeSideCalls: Boolean = false): Long? {
            m ?: return null
            val input = m.allInputTokens
            val output = m.allOutputTokens
            val tokens = if (includeSideCalls && input != null && output != null) input + output else m.tokens
            return tokens.takeIf { it > 0 }
        }

        /** [runIds] are the rounds that have ended in this dialogue (the same one is only counted once); when there is no number, it is null and the interface is not displayed. */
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
