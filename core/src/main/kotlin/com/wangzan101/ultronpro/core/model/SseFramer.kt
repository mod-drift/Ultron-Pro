package com.wangzan101.ultronpro.core.model

/**
 * SSE Frame Splitting: Feed in line by line, accumulate `data:` lines, and if an empty line appears, combine it into an event and hand it over; Other fields (event:, id:, comments) are not read.
 * Streaming read and "the whole reply is actually SSE" are shared in both places.
 * Events with blank data (some gateways use empty `data:` to keep alive) not handed over: it has no content, and no protocol has an event with an empty load,
 * Handing it over to downstream will only cause the entire reply to be broken as bad JSON.
 */
internal class SseFramer {
    private val data = mutableListOf<String>()

    /** Hey a line; This line returns when an event ends; otherwise, it returns null. */
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += payload(line); null }
        else -> null
    }

    /** Hand over the event that hasn't encountered a blank line (called at the end of the flow); Returns null if none or if the data is blank. */
    fun flush(): String? {
        if (data.isEmpty()) return null
        val event = data.joinToString("\n")
        data.clear()
        return event.takeIf { it.isNotBlank() }
    }

    companion object {
        /** This row is in the delivery data field `data:`); Comments, events/id/retry, and blank lines are just streams with no content. */
        fun isData(line: String): Boolean = line.startsWith("data:")

        /**
         * This line contains content: `data:` and after removing the prefix and a space, it remains empty. Events with blank data are only saved (see class notes),
         * Pause watchdogs in streaming read, like comment lines, do not count as it.
         */
        fun carriesData(line: String): Boolean = isData(line) && payload(line).isNotBlank()

        private fun payload(line: String) = line.removePrefix("data:").removePrefix(" ")
    }
}
