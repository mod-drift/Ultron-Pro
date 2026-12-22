package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * In addition to the conversation adapter, the same method should be used to report errors (such as speech to text): send a request and convert the HTTP status and error content into [ModelError].
 * The mapping itself is moved from each adapter as it is, and the adapter is changed here to avoid changing the two copies.
 */
object ModelHttp {
    class Reply(val status: Int, val retryAfter: String?, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    /** Make a request and read the reply; if the network fails, [ModelError.Network] will be thrown. Canceling the coroutine will cancel the request. */
    suspend fun send(http: OkHttpClient, request: Request): Reply =
        HttpSupport.execute(http, request).let { Reply(it.status, it.retryAfter, it.body) }

    /**
     * Wrong mapping of OpenAI compatible interface (same set of dialogue and transcription). [model] is the requested model name.
     * HTTP errors (>= 400) without more specific explanations will all be attributed to [ModelError.Server] (MK-1 Batch 2: Classification is based on status code, not whether the body can be parsed,
     * The backup link can survive); only if the content of HTTP 200 cannot be parsed, it will be [ModelError.BadResponse].
     */
    fun openAiError(status: Int, retryAfter: String?, body: String, model: String): ModelError =
        ModelAccessErrors.of(status, body, model) ?: reasoningEffortRejected(status, body) ?: when {
            status == 400 && errorCode(body) in Refusal.ERROR_CODES -> ModelError.ContentRefused()
            status == 401 -> ModelError.Auth()
            status == 402 || body.contains("insufficient_quota") -> ModelError.QuotaExceeded()
            status == 429 -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, body))
            contextTooLong(status, body) -> ModelError.ContextTooLong()
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 403 -> ModelError.Auth()
            else -> fallback(status, body)
        }

    /** The ending when various error mapping companies cannot recognize the specific cause: 5xx is a server error, and the rest >= 400 include error details, either error codes or incomprehensible replies. */
    fun fallback(status: Int, body: String): ModelError = when {
        status in 500..599 -> ModelError.Server(status)
        status >= 400 -> ModelError.Server(status, ModelAccessErrors.detail(body))
        else -> ModelError.BadResponse("HTTP $status ${body.take(200)}")
    }

    /** `error.code` in the error content (if not available, take `error.type`); if not read, it will be null. */
    private fun errorCode(body: String): String? {
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject ?: return null
        return ((error["code"] ?: error["type"]) as? JsonPrimitive)?.contentOrNull
    }

    /** Error frames in HTTP 200 SSE are also handed over to retry and backup according to HTTP error classification. */
    fun streamError(root: JsonObject): ModelError? {
        val error = root["error"] ?: return null
        val errorObject = error as? JsonObject
        val type = (errorObject?.get("type") as? JsonPrimitive)?.contentOrNull
            ?: (root["type"] as? JsonPrimitive)?.contentOrNull
        val detail = (errorObject?.get("message") as? JsonPrimitive)?.contentOrNull
        val code = (errorObject?.get("code") as? JsonPrimitive)?.contentOrNull
        if (code in Refusal.ERROR_CODES || type in Refusal.ERROR_CODES) return ModelError.ContentRefused()
        return when (type) {
            "rate_limit_error", "rate_limit_exceeded" -> ModelError.RateLimited(null)
            "overloaded_error" -> ModelError.Server(529, detail)
            // OpenAI compatible server_error, Anthropic are all occasional upstream failures, as is HTTP 5xx.
            "server_error", "api_error" -> ModelError.Server(500, detail)
            else -> if (saysContextTooLong(error.toString())) ModelError.ContextTooLong()
            else ModelError.BadResponse(error.toString().take(200))
        }
    }

    /** HTTP 400 error says that the request exceeds the context of the model (see [saysContextTooLong]). OpenAI compatibility, Responses, and Anthropic interfaces are shared; all three interfaces of services running on this machine can be opened. */
    fun contextTooLong(status: Int, body: String): Boolean = status == 400 && saysContextTooLong(body)

    /** HTTP 400 clearly indicates that the reflection strength parameter is invalid. Only the parameter name or the full protocol field is recognized, and is not assumed by any unsupported text. */
    fun reasoningEffortRejected(status: Int, body: String): ModelError.ReasoningEffortRejected? {
        if (status != 400) return null
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = root?.get("error") as? JsonObject
        val param = (error?.get("param") as? JsonPrimitive)?.contentOrNull ?: (root?.get("param") as? JsonPrimitive)?.contentOrNull
        val lower = body.lowercase()
        val namesParameter = param in setOf("reasoning.effort", "reasoning_effort") ||
            (param == null && ("reasoning.effort" in lower || "reasoning_effort" in lower))
        val rejected = listOf("invalid", "unsupported", "not supported", "unknown").any { it in lower }
        return if (namesParameter && rejected) ModelError.ReasoningEffortRejected(ModelAccessErrors.detail(body)) else null
    }

    /**
     * The error statement says the request goes beyond the context of the model
     * 「exceeds the available context size」、「is longer than the model's context length」、「exceeds the context window」、
     * 「is greater than the context length"and when I bring the map,is longer than the maximum model length」…):
     * "Before above" / Longer than / Greater than / maxIt's not far behind.(In the same sentence)Follow the length, size, upper limit, window or model length of the context,Case-neutral;
     * I thought so. `context_length`、「maximum context* As usual *;"and a copy of the old version of our machine service."loaded with context length of only」。
     * The only words that are mentioned are "context window": the error may have been reflected in the request.
     */
    internal fun saysContextTooLong(text: String): Boolean = CONTEXT_TOO_LONG.containsMatchIn(text)

    private val CONTEXT_TOO_LONG = Regex(
        """(?:exceed|longer than|larger than|greater than|max)[^.\n]{0,40}?(?:context[ _](?:length|size|limit|window)|model[ _]length)|context_length|maximum context|context length of only""",
        RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Gemini responds to HTTP 400 (INVALID_ARGUMENT) for invalid Keys, and the reason is written in the content: `error.details[*].reason` Yes
     * `API_KEY_INVALID`, or `error.message`, states that "API key not valid". Only these two are counted as Key invalid;
     * Other 400s (illegal parameters, incorrectly written model names, rejected content, etc.) cannot be misjudged as authentication issues.
     */
    fun isGeminiInvalidKey(status: Int, body: String): Boolean {
        if (status != 400) return false
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val reasons = (error?.get("details") as? JsonArray)?.mapNotNull { detail ->
            ((detail as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        if (reasons.any { it == "API_KEY_INVALID" }) return true
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        return "API_KEY_INVALID" in message || "API key not valid" in message
    }

    /** Error mapping of Gemini native interface. */
    fun geminiError(status: Int, retryAfter: String?, body: String, model: String): ModelError {
        val err = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val st = (err?.get("status") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        val lower = msg.lowercase()
        ModelAccessErrors.of(status, body, model)?.let { return it }
        return when {
            status == 401 || status == 403 -> ModelError.Auth()
            // The invalid Key returns the 400+API_KEY_INVALID, not the request itself: the bad Key will be depleted and replaced by the next one by failure to process it by default
            isGeminiInvalidKey(status, body) -> ModelError.Auth()
            // This model is zero-scaled 429 that is not recognized; the rest of 429 is treated by retryable limit stream (which is mixed with a volume file and cannot be reliably distinguished)
            status == 429 || st == "RESOURCE_EXHAUSTED" -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, msg))
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 413 || (status == 400 && lower.contains("token") &&
                (lower.contains("exceed") || lower.contains("too long") || lower.contains("maximum"))) -> ModelError.ContextTooLong()
            else -> fallback(status, body)
        }
    }
}
