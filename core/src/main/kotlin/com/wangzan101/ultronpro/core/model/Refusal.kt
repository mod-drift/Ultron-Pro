package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The UCR of "debated content" is different: fluent, non-flux, whole response, wrong frame is all here, and is all in [ModelError.ContentRefused].
 * The rejected reply was not accepted even if it was accompanied by a text or a call: it was cut half, and it was wrong to deliver or execute it; the empty reply could not be asked again as "no words".
 *
 * - Gemini: `promptFeedback.blockReason`, or the candidate `finishReason` is one of [GEMINI_FINISHES] (dialogue, drawing, reading aloud in the same group).
 * - Chat Completions:`finish_reason = content_filter`, or there is `refusal` in message/increment; the code of HTTP error or error frame is one of [ERROR_CODES].
 * - Anthropic:`stop_reason = refusal`。
 * - Responses: There is a `refusal` block in the output, or `incomplete_details.reason = content_filter`.
 */
object Refusal {
    val GEMINI_FINISHES = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    const val CHAT_FINISH = "content_filter"
    const val ANTHROPIC_STOP = "refusal"
    /** OpenAI compatible interface (including Azure) uses HTTP 400 or error frame to report the error code when the content is rejected. */
    val ERROR_CODES = setOf("content_filter", "content_policy_violation")

    /** The hint in the Gemini response (whole or one frame) is blocked: `promptFeedback.blockReason`. */
    fun geminiBlocked(root: JsonObject): Boolean =
        ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull != null

    /** If [refused] is true, throw [ModelError.ContentRefused]. */
    fun check(refused: Boolean) {
        if (refused) throw ModelError.ContentRefused()
    }
}
