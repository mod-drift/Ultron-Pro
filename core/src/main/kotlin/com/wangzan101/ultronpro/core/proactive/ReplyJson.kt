package com.wangzan101.ultronpro.core.proactive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Read the model's response with active capability (judgment, induction): only recognize the last JSON value of the reply; that is the model's conclusion.
 * Even if the previous (thinking process, restatement notification) contains an object resembling an answer, it doesn't count: the notification is written by a third party, and the paraphrased "answer" may be injected.
 * Pure functions; Only standard JSON is recognized: only numbers, true, false, and null without quotes (kotlinx does not check this when reading the tree; it checks separately here).
 * A segment ending with `[n1, n2]` does not count as an array.
 */
internal object ReplyJson {
    /** If the reply is this long, it won't be read (whole batch fails). */
    const val MAX_CHARS = 32_000
    /** When finding the ending value, try at most this many starting points; if you have more, you won't be able to read it. */
    const val MAX_STARTS = 200

    private val strict = Json

    sealed interface Ending {
        /** Return with this JSON object or array (the outermost one). */
        data class Value(val element: JsonElement) : Ending
        /** Replies do not end with a JSON value (the last word is not `}` / [`]`, or the ending paragraph cannot be read as a single value). */
        data object None : Ending
        /** Too many starting points, not finished: when you can't read it. */
        data object GaveUp : Ending
    }

    /** Remove the leading and trailing spaces, mark the first line of code with the code block (''][[' or '[''json) and the trailing ''', then remove the spaces again. Look at both ends separately (first think of a paragraph before giving the code block, the beginning is unmarked). */
    fun normalise(raw: String): String {
        var s = raw.trim()
        if (s.startsWith(FENCE)) {
            val nl = s.indexOf('\n')
            val tag = (if (nl < 0) s else s.substring(0, nl)).substring(FENCE.length).trim()
            if (tag.isEmpty() || tag.equals("json", ignoreCase = true)) s = if (nl < 0) "" else s.substring(nl + 1)
        }
        s = s.trimEnd()
        if (s.endsWith(FENCE)) s = s.substring(0, s.length - FENCE.length)
        return s.trim()
    }

    /**
     * [text] The JSON value ending with [[normalise]): When ending with `}`, find the outermost object that ends at the end; when ending with `]`, find the outermost array.
     * Try each `{` / [`[` from left to right; the first one that says "from it to the end is exactly this value" is: Up to [MAX_STARTS] attempts.
     */
    fun ending(text: String): Ending {
        val open = when (text.lastOrNull()) {
            '}' -> '{'
            ']' -> '['
            else -> return Ending.None
        }
        var tried = 0
        var from = text.indexOf(open)
        while (from >= 0) {
            if (++tried > MAX_STARTS) return Ending.GaveUp
            val e = try { strict.parseToJsonElement(text.substring(from)) } catch (e: Exception) { null }
            if (e != null && (if (open == '{') e is JsonObject else e is JsonArray) && standard(e)) return Ending.Value(e)
            from = text.indexOf(open, from + 1)
        }
        return Ending.None
    }

    private const val FENCE = "```"

    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    /** Values without quotes are numbers, true, false, or null. No recursion (deep nesting won't cause stack crash). */
    private fun standard(root: JsonElement): Boolean {
        val stack = ArrayDeque<JsonElement>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            when (val e = stack.removeLast()) {
                is JsonObject -> e.values.forEach(stack::addLast)
                is JsonArray -> e.forEach(stack::addLast)
                is JsonPrimitive -> if (!e.isString && e.content != "true" && e.content != "false" && e.content != "null" &&
                    !NUMBER.matches(e.content)) return false
            }
        }
        return true
    }
}
