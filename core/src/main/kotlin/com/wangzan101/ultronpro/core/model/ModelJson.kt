package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Read the JSON returned by the model as required (verification conclusions, route matching, memory changes...). Different models have different styles of submission: code blocks, a few sentences before and after,
 * Think of a paragraph before giving it, an object is followed by a description with curly brackets, the key name is cased or written differently. These are uniformly tolerated here;
 * If you really can’t read it, ask again. It’s clear that only JSON([completeParsed]) is required.
 */
object ModelJson {
    private val lenient = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The first bracket-equipped fragment in the reply that can be read as a JSON object (the brackets in the string do not count); null if not. */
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

    /** Starting from { of [start], the position of trimmed }; unbalanced is -1. */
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

    /** Remove case, underscores, hyphens, and spaces before key name comparison (differences in writing in verdict, Verdict, and final_verdict). */
    private fun key(k: String) = k.lowercase().filter { it.isLetterOrDigit() }

    /** Press [names] to search in order (different writing methods will be recognized); if there is no one, it will be null. */
    fun JsonObject.field(vararg names: String): JsonElement? {
        for (n in names) {
            this[n]?.let { return it }
            val want = key(n)
            entries.firstOrNull { key(it.key) == want }?.let { return it.value }
        }
        return null
    }

    /** A sentence added when I couldn’t read it the first time. */
    const val JSON_ONLY = "The previous reply does not read JSON. Please output only one JSON object, do not mark the code block, do not want any other text, format system tips."

    /**
     * Switch the model and read the reply using [parse]; if you cannot read it, then re-examine the reply and [JSON_ONLY] back. Do not act on null twice.
     * Model errors (exceptions) are thrown to the caller as usual.
     */
    suspend fun <T : Any> completeParsed(model: ChatModel, system: String, messages: List<Message>, parse: (String) -> T?): T? {
        val first = model.complete(system, messages, emptyList())
        val firstText = first.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        parse(firstText)?.let { return it }
        val retry = messages + Message(Role.Assistant, listOf(Part.Text(firstText.ifBlank { "(empty)" })), Author.UltronPro) +
            Message(Role.User, listOf(Part.Text(JSON_ONLY)), Author.UltronPro)
        val second = model.complete(system, retry, emptyList())
        return parse(second.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }
}
