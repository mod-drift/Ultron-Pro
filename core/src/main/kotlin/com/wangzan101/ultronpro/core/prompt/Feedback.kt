package com.wangzan101.ultronpro.core.prompt

/**
 * The tool's results and the feedback text to the model in the main loop (prompts, error descriptions, reminders, reference titles) are all in the .md file under prompts/feedback/:
 * Each entry starts with a single line of "## keys"; the original text is from below to the next (multiple lines allowed; blank lines at the beginning and end do not count); {{name}} Filled in by the caller.
 */
object Feedback {
    /** Feedback documents; The key is unique across all files. */
    val FILES = listOf("tools", "loop")
    private val HEADING = Regex("^## ([a-z0-9_.]+)$")

    private val entries: Map<String, String> by lazy {
        val out = LinkedHashMap<String, String>()
        for (f in FILES) parse(Prompts.read("feedback/$f.md")).forEach { (k, v) -> check(out.put(k, v) == null) { "duplicate feedback key $k" } }
        out
    }

    /** Each item in a feedback file (key → original text) is arranged in the order they appear; Explanations prior to Article 1 do not count. */
    fun parse(text: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var key: String? = null
        val body = mutableListOf<String>()
        fun flush() { key?.let { out += it to body.joinToString("\n").trim('\n') }; body.clear() }
        for (line in text.lines()) {
            val m = HEADING.matchEntire(line)
            if (m != null) { flush(); key = m.groupValues[1] } else if (key != null) body += line
        }
        flush()
        return out
    }

    operator fun get(key: String): String = Prompts.fill(raw(key), emptyMap())

    fun format(key: String, vararg vars: Pair<String, Any?>): String = Prompts.fill(raw(key), vars.toMap())

    fun has(key: String): Boolean = key in entries

    /** Keys starting with [prefix], with prefixes removed (for example, explanations given by error codes). */
    fun section(prefix: String): Map<String, String> =
        entries.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }

    val keys: Set<String> get() = entries.keys

    private fun raw(key: String): String = checkNotNull(entries[key]) { "missing feedback $key" }
}
