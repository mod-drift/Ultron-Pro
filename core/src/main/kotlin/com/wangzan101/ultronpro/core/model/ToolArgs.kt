package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * When the parameters called by tools in the history are returned to the model, they are uniformly sent here. The parameters provided by the model may not be valid JSON objects (truncated, redundant text, arrays, ......),
 * Returning as is causes the next round of requests to be rejected by the server at 400, causing the task to freeze; All four adapters should be replaced with empty objects `{}` before resending.
 * The issue of incorrect parameters has already been explained to the model in the tool results at this step.
 */
internal object ToolArgs {
    /** Parameters are used as JSON objects (Anthropic `input`, Gemini [`args`). */
    fun obj(argsJson: String): JsonObject =
        runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    /** Parameters are JSON strings (OpenAI-compatible, Responses [`arguments`): legitimate objects are sent as-is; otherwise, `{}`. */
    fun wire(argsJson: String): String =
        if (runCatching { Json.parseToJsonElement(argsJson).jsonObject }.isSuccess) argsJson else "{}"
}
