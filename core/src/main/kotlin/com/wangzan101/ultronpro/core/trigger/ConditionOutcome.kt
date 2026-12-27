package com.wangzan101.ultronpro.core.trigger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Machine results of condition inspection; Failure to parse and execute failure cannot be considered as invalid conditions. */
sealed interface ConditionOutcome {
    /** [value] is the key value to compare next time (e.g., "minimum ¥620"); if not provided, it is null. */
    data class Checked(val met: Boolean, val evidence: String?, val value: String? = null) : ConditionOutcome
    data class Error(val reason: String) : ConditionOutcome

    companion object {
        const val VALUE_MAX = 80
        private const val EVIDENCE_MAX = 500

        fun parse(answer: String): ConditionOutcome {
            val raw = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val body = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return Error("The conditional check did not return readable results")
            val met = (body["met"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return Error("Condition check results lack met status")
            val evidence = text(body["evidence"])?.let { cut(it, EVIDENCE_MAX) }
            val value = text(body["value"])?.let(::normalize)?.ifEmpty { null }
            return Checked(met, evidence, value)
        }

        /** Strings, numbers, and booleans are taken as is; JSON null, objects, arrays are treated as none. */
        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

        private val FORMAT = Regex("\\p{Cf}")
        // Android regex (ICU) does not recognize (? U) This type of inline tag; Use \p{Z} to collect full-width spaces, non-breaking spaces, and line/paragraph separators
        private val BLANK = Regex("[\\s\\p{Cc}\\p{Z}]+")

        /** The observed values will enter the plan page and the next check instruction: remove formatting characters, combine spaces with control characters into a single space, and cut the character (code point) to [VALUE_MAX]. */
        private fun normalize(raw: String): String {
            val flat = raw.replace(FORMAT, "").replace(BLANK, " ").trim()
            return cut(flat, VALUE_MAX).trimEnd()
        }

        /** Clipping by character (code point) to [max]; proxy pairs like emojis will not be cut in half. */
        private fun cut(s: String, max: Int): String =
            if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))
    }
}
