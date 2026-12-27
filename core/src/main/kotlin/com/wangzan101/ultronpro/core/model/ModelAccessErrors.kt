package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Shared by all adapters: HTTP 400 / 403 / 404 error content says "this model is not working," rather than recognizing which type it is when the key or request itself is incorrect.
 * Each vendor has different error reporting formats and wording. Here, we will only check if the content includes these categories of statements (case-indiscriminate):
 * - Tools are not supported ("does not support tools", "function calling is not supported", "does not support tools"...) → [ModelError.ToolsUnsupported];
 * - This model cannot use the current interface (the service provider requires a different interface shape, such as "Model ... must be called via /messages」、
 *   "unsupported_model"..., see [ENDPOINT_MISMATCH])→ [ModelError.ModelNotAvailable]], with the server's original words:
 *   You need to change the model or interface type, just like 'This account can't use it,' then try the next one;
 * - This account cannot use this model ("not activated", "not authorized to access this model", "does not have access to the model")
 *   "Model.AccessDenied", "Not enabled", "No permission"...), or this model has been taken offline ("no longer available", "has been retired"
 *   「model … is deprecated" "offline"...) → [ModelError.ModelNotAvailable], with the server's original words;
 * - This model does not exist ("model_not_found", "model not found", "model does not exist", "not found for API version", "model does not exist"...)
 *   → [ModelError.ModelNotFound], with the original JSON text ([jsonDetail]).
 * 404 It does not mention that in the first two categories, the caller still handles the model not found as usual (also with [jsonDetail]); If it is not recognized as null, the caller handles it according to the status code. 401 is always a key issue, so I don't look at it.
 *
 * HTTP 429 generally limits bandwidth or runs out of quota, and the caller handles it; Only the content says the account's limit on this model is zero ("limit: 0")
 * "doesn't have a free quota tier"..., see [QUOTA_ZERO]) that this model is unusable, and give [ModelError.ModelNotAvailable]: No matter how long you wait, it won't be ready; you need to switch to a new model.
 */
object ModelAccessErrors {
    private val json = Json { ignoreUnknownKeys = true }

    private val TOOLS_UNSUPPORTED = listOf(
        "does not support tools", "does not support tool", "doesn't support tools", "tools is not supported", "tools are not supported",
        "tool use is not supported", "tool calling is not supported", "function calling is not supported",
        "does not support function calling", "Tools are not supported", "Function calls are not supported", "\u4e0d\u652f\u6301 function call",
    )

    private val NOT_AVAILABLE = listOf(
        "not activated", "not been activated", "model.accessdenied", "model access denied", "accessdenied.unpurchased",
        "not authorized to access this model", "not authorized to use this model", "not authorized to access the model",
        "do not have access to the model", "does not have access to the model", "does not have access to model",
        "do not have access to model", "no access to model", "no permission to access the model", "no permission to use the model",
        "model_not_available", "model is not available", "model not available", "not available for your account",
        "is not available on", "not available on", "not allowed to access", "require_workers_paid",
        "has been deprecated", "was deprecated",
        "Not yet opened", "Not activated", "Not yet open", "No permission", "No permission to use", "No access allowed", "No right to use it",
        // The model has been taken offline
        "no longer available", "has been retired", "has been discontinued", "has been shut down",
        "Offline", "Deactivated", "Removed from shelves", "Service has stopped",
    )

    /**
     * Saying "This model cannot go through this interface": A service provider separates the model by interface shape (for example, a certain model series is only attached to `/messages`,
     * On the path compatible with OpenAI, calling it always returns 400 "must be called via /provider/v1/messages"), switching to a different interface type,
     * Or switch to the next model to work. It's not a key, address, or network issue. When this model doesn't work, try the next one.
     * It only counts when the error is about the model (see [aboutTheModel]): "Your API key is not supported for this endpoint" refers to Key,
     * As usual, the caller handles it according to the status code (403 is a key issue, and the entire save is still blocked).
     */
    private val ENDPOINT_MISMATCH = listOf(
        "unsupported_model",
        "must be called via",
        "only supported in v1/",
        "not supported for this endpoint",
        "unsupported for this endpoint",
    )

    /** Saying "Model..." Deprecated / Deprecated": Simply deprecated may mean a parameter is deprecated, and it must be mentioned in conjunction with the model. */
    private val MODEL_RETIRED = Regex("""\bmodels?\b[^;,\n]{0,80}?\b(?:is|has been|was)\s+(?:deprecated|retired)|\bdeprecated\s+models?\b""")

    /** 429 says the account has zero credit limit on this model: count to `limit: 0`, [`"quotaValue": "0"`, or explicitly state there is no free credit file. */
    private val QUOTA_ZERO = Regex(
        """\blimit\s*:\s*0(?![\d.])|"quotavalue"\s*:\s*"?0"?\s*[,}]|(?:doesn't|does not|don't|do not) have (?:a |any )?free quota tier|has no free quota tier""",
    )

    private val NOT_FOUND = listOf(
        "model_not_found", "model not found", "model does not exist", "model not exist", "no such model", "unknown model",
        "not found for api version", "The model does not exist", "Model not found",
    )

    /** [model] is the model name of the request. */
    fun of(status: Int, body: String, model: String): ModelError? {
        val lower = body.lowercase()
        if (status == 429) return if (QUOTA_ZERO.containsMatchIn(lower)) ModelError.ModelNotAvailable(model, detail(body), status) else null
        if (status != 400 && status != 403 && status != 404) return null
        return when {
            TOOLS_UNSUPPORTED.any { it in lower } -> ModelError.ToolsUnsupported(model)
            ENDPOINT_MISMATCH.any { it in lower } && aboutTheModel(lower, body, model) -> ModelError.ModelNotAvailable(model, detail(body), status)
            NOT_AVAILABLE.any { it in lower } || MODEL_RETIRED.containsMatchIn(lower) -> ModelError.ModelNotAvailable(model, detail(body), status)
            status != 404 && NOT_FOUND.any { it in lower } -> ModelError.ModelNotFound(model, jsonDetail(body))
            else -> null
        }
    }

    /** An error refers to the model itself: mentioning the model (including `unsupported_model`, [`"param":"model"`), or directly clicking the requested model name in the original statement. */
    private fun aboutTheModel(lower: String, body: String, model: String): Boolean =
        "model" in lower || (model.isNotBlank() && model.lowercase() in (said(body) ?: body).lowercase())

    /** Server-side original language: in JSON ([said]), either JSON or the entire segment; Too long truncation ([clip]). */
    internal fun detail(body: String): String = clip(said(body) ?: body)

    /** Same as [detail], but as long as the original in JSON is not JSON (HTML pages or empty content that are reverse-proxy when the address is incorrect) are empty. */
    internal fun jsonDetail(body: String): String = said(body)?.let(::clip).orEmpty()

    /** Remove blank spaces at the beginning and end; When it exceeds [DETAIL_MAX] characters, it is truncated and ends with a "..." mark, indicating there are more afterwards. */
    internal fun clip(text: String): String =
        text.trim().let { if (it.length <= DETAIL_MAX) it else it.takeWhole(DETAIL_MAX).trimEnd() + "…" }

    /** In JSON objects (some service arrays take the first one), `error.message`, [`error` (when strings), `message`, `msg`, `detail`; None of them are null. */
    private fun said(body: String): String? {
        val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
        val root = parsed as? JsonObject ?: (parsed as? JsonArray)?.firstOrNull() as? JsonObject
        val err = root?.get("error")
        val errorsArray = (root?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject
        return (err as? JsonObject)?.str("message") ?: (err as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: errorsArray?.str("message")
            ?: root?.str("message") ?: root?.str("msg") ?: root?.str("detail")
    }


    private const val DETAIL_MAX = 160
}
