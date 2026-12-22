package com.wangzan101.ultronpro.core.trigger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The machine result of the condition check; neither failure to parse nor execution failure can be regarded as the condition not being met. */
sealed interface ConditionOutcome {
    /** [value] It's the key value of the next round.(Like "Minimum" ¥620」),When you check it out, null。 */
    data class Checked(val met: Boolean, val evidence: String?, val value: String? = null) : ConditionOutcome
    data class Error(val reason: String) : ConditionOutcome

    companion object {
        const val VALUE_MAX = 80
        private const val EVIDENCE_MAX = 500

        fun parse(answer: String): ConditionOutcome {
            val raw = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val body = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return Error("Conditions check does not return readable results")
            val met = (body["met"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return Error("The condition check result is missing met status")
            val evidence = text(body["evidence"])?.let { cut(it, EVIDENCE_MAX) }
            val value = text(body["value"])?.let(::normalize)?.ifEmpty { null }
            return Checked(met, evidence, value)
        }

        /** Strings, numbers, and Boolean are taken as they are; JSON null, objects, and arrays are treated as none. */
        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

        private val FORMAT = Regex("\\p{Cf}")
        // The law of Andre.(ICU)I don't recognize it. (?U) This type of inline tag;Use \p{Z} Full-angle spaces, no line breaks and lines/Part Separator
        private val BLANK = Regex("[\\s\\p{Cc}\\p{Z}]+")

        /** The observed value will be entered into the planning page and the next check instruction: remove the format characters, combine the blank and control characters into one space, and cut off by character (code point) to [VALUE_MAX]. */
        private fun normalize(raw: String): String {
            val flat = raw.replace(FORMAT, "").replace(BLANK, " ").trim()
            return cut(flat, VALUE_MAX).trimEnd()
        }

        /** Truncated by character (code point) to [max], emoji and other surrogate pairs will not be cut in half. */
        private fun cut(s: String, max: Int): String =
            if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))
    }
}
