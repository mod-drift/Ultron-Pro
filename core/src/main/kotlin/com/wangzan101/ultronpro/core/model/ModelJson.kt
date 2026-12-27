package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Read the JSON (verification conclusion, route matching, memory changes, ......) returned by the model as requested. Different models look different when returned: applying code blocks, adding a few sentences before and after,
 * Think of a paragraph first, then give it; after an object, follow a curly parenthesis description, and the key name is different in case or case. All of this is tolerated here;
 * If you really can't read it, ask again, and make sure only JSON([completeParsed]).
 */
object ModelJson {
    private val lenient = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The first segment in the reply that can be read as a JSON object, bracket-balanced (parentheses in strings do not count); Not null. */
    fun firstObject(text: String): JsonObject? {
        var from = text.indexOf('{')
        while (from >= 0) {
            val end = balancedEnd(text, from)
            if (end > from) {
                val obj = lenient.jsonObjectOrNull(text.substring(from, end + 1))
                if (obj != null) return obj
            }
            from = text.indexOf('{', from + 1)
        }
        return null
    }

    /** Starting from { in [start], the position of the trimming }; The uneven balance is -1. */
    private fun balancedEnd(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
        }
        return -1
    }

    /** Remove capitalization, underscores, hyphens, and spaces (differences in verdict, verdict, final_verdict before key name matching). */
    private fun key(k: String) = k.lowercase().filter { it.isLetterOrDigit() }

    /** Find them in order by [names] (different forms can be recognized); None of them are null. */
    fun JsonObject.field(vararg names: String): JsonElement? {
        for (n in names) {
            this[n]?.let { return it }
            val want = key(n)
            entries.firstOrNull { key(it.key) == want }?.let { return it.value }
        }
        return null
    }

    /** A sentence added when I couldn't read it the first time. */
    const val JSON_ONLY = "Previous reply failed to read JSON. Please output only one JSON object, do not use code block markup, do not use any other text, and format as prompted by the system."

    /**
     * Adjust the model once and use [parse] to read and reply; If you can't read it, just follow that reply and [JSON_ONLY] and ask again. Twice does not act null.
     * Model errors (exceptions) are still thrown to the caller as usual.
     */
    suspend fun <T : Any> completeParsed(model: ChatModel, system: String, messages: List<Message>, parse: (String) -> T?): T? {
        val first = model.complete(system, messages, emptyList())
        val firstText = first.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        parse(firstText)?.let { return it }
        val retry = messages + Message(Role.Assistant, listOf(Part.Text(firstText.ifBlank { "(Empty)" })), Author.UltronPro) +
            Message(Role.User, listOf(Part.Text(JSON_ONLY)), Author.UltronPro)
        val second = model.complete(system, retry, emptyList())
        return parse(second.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }
}
