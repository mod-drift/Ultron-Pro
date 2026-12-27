package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Unified recognition of "content rejected": Different schools have different interpretations; stream, non-stream, entire replies and error frames are all recognized here and all are submitted as [ModelError.ContentRefused].
 * Rejected replies are not accepted, even if they include a fragment of text or are called: they are half-cut and are neither properly handed over nor executed; Empty replies shouldn't be treated as "nothing said" and asked again.
 *
 * - Gemini: `promptFeedback.blockReason`, or candidate `finishReason` is one of [GEMINI_FINISHES] (in the same group as dialogue, raw images, and reading aloud).
 * - Chat Compliance: `finish_reason = content_filter`, or messages containing `refusal`; The code for HTTP error or error frames is one of [ERROR_CODES].
 * - Anthropic:`stop_reason = refusal`。
 * - Responses: The output contains `refusal` blocks, or `incomplete_details.reason = content_filter`.
 */
object Refusal {
    val GEMINI_FINISHES = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    const val CHAT_FINISH = "content_filter"
    const val ANTHROPIC_STOP = "refusal"
    /** Error code when content is rejected via HTTP 400 or error frames on OpenAI-compatible interfaces (including Azure). */
    val ERROR_CODES = setOf("content_filter", "content_policy_violation")

    /** Prompt word blocked in Gemini replies (entire or frame): `promptFeedback.blockReason`. */
    fun geminiBlocked(root: JsonObject): Boolean =
        ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull != null

    /** [refused] If true, throw [ModelError.ContentRefused]. */
    fun check(refused: Boolean) {
        if (refused) throw ModelError.ContentRefused()
    }
}
