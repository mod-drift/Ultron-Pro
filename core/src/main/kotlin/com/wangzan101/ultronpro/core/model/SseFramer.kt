package com.wangzan101.ultronpro.core.model

/**
 * SSE framing: Feed in line by line, save the `data:` line, and when encountering a blank line, combine it into an event and hand it over; other fields (event:, id:, comments) are not read.
 * The two sites are shared by the ‘Full-reading and ‘the whole response is in fact SSE’.
 * Events with blank data (some gateways use empty `data:` to keep alive) are not handed over: they have no content, and each protocol does not have empty load events.
 * Handing it to the downstream will only be treated as bad JSON and interrupt the entire reply.
 */
internal class SseFramer {
    private val data = mutableListOf<String>()

    /** Feed a line; return it when this line ends an event, otherwise return null. */
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += payload(line); null }
        else -> null
    }

    /** Hand over the event that has not encountered a blank line (called when the stream ends); return null if there is no or the data is blank. */
    fun flush(): String? {
        if (data.isEmpty()) return null
        val event = data.joinToString("\n")
        data.clear()
        return event.takeIf { it.isNotBlank() }
    }

    companion object {
        /** This line delivers data (`data:` field); comments, event / id / retry and empty lines are just the frame of the stream without content. */
        fun isData(line: String): Boolean = line.startsWith("data:")

        /**
         * This line contains content: `data:` and is not empty after removing the prefix and a space. Events with blank data are just keepalives (see class annotation),
         * The pause watchdog of streaming reading and the comment line are not counted.
         */
        fun carriesData(line: String): Boolean = isData(line) && payload(line).isNotBlank()

        private fun payload(line: String) = line.removePrefix("data:").removePrefix(" ")
    }
}
