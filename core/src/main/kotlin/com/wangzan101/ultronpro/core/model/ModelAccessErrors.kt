package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The various adapters share the same: HTTP 400 / 403 4KT 404, the error in the statement is "This model is not good", not Key or the request itself, and it is not right, which one.
 * The format and wording of the error are different from one country to another, and only the following are the types of statements (both in size and size):
 * - Caller Not Supported(「does not support tools」「function calling is not supported"Do not support tools"...)→ [ModelError.ToolsUnsupported];
 * - This model cannot go through the current interface.(The service provider requires another interface shape.,"and it's like, "Model … must be called via /messages」、
 *   "unsupported_model" - see [ENDPOINT_MISMATCH] - [ModelError.ModelNotAvailable], with the original words of the service:
 *   Instead of a model or a new type of interface, it's like "This account doesn't work" and then try to go next;
 * - This account cannot be used for this model
 *   "Model.AccessDenied" "not open" "not allowed"... or the model is offline ( "no2KTKavailable" "hasK5KTKretired"
 *   "model is2KT" "Doneline"...)
 * - There's no model.(「model_not_found」「model not found」「model does not exist」「not found for API version"The model does not exist...")
 * → [ModelError.ModelNotFound], bring the original words in JSON ([jsonDetail]).
 * If 404 is not mentioned in the first two categories, the caller will still handle it as the model cannot be found (also bring [jsonDetail]); if it is not recognized, it will be null, and the caller will handle it as the status code. 401 is always a Key problem, don’t look at it.
 *
 * HTTP 429 is typically run-off or limit, processed by the caller; only the contents say that the account number is zero in this model ( "limit: 0")
 * 「doesn't have a free quota tier」…,See [QUOTA_ZERO])Time is not going to work.,Here. [ModelError.ModelNotAvailable]:It won't be long.,We'll have to change the model.
 */
object ModelAccessErrors {
    private val json = Json { ignoreUnknownKeys = true }

    private val TOOLS_UNSUPPORTED = listOf(
        "does not support tools", "does not support tool", "doesn't support tools", "tools is not supported", "tools are not supported",
        "tool use is not supported", "tool calling is not supported", "function calling is not supported",
        "does not support function calling", "does not support tool", "does not support function calling", "does not support function calling",
    )

    private val NOT_AVAILABLE = listOf(
        "not activated", "not been activated", "model.accessdenied", "model access denied", "accessdenied.unpurchased",
        "not authorized to access this model", "not authorized to use this model", "not authorized to access the model",
        "do not have access to the model", "does not have access to the model", "does not have access to model",
        "do not have access to model", "no access to model", "no permission to access the model", "no permission to use the model",
        "model_not_available", "model is not available", "model not available", "not available for your account",
        "is not available on", "not available on", "not allowed to access", "require_workers_paid",
        "has been deprecated", "was deprecated",
        "Not activated", "Not activated", "Not activated yet", "No permission", "No permission to use", "No permission to access", "No permission to use",
        // The model is offline
        "no longer available", "has been retired", "has been discontinued", "has been shut down",
        "Offline", "Deactivated", "Removed", "Service discontinued",
    )

    /**
     * The following is a post that says, "This model cannot go through this interface": a service provider opens the model by the interface shape (e.g. a system model is only hanging on `/messages`, and the model is not allowed to use this interface)
     * Yes. OpenAI Call it on the compatible road. 400 「must be called via /provider/v1/messages」),Change the type of interface,
     * Or the next model. It's not a question of Key, address, or network, when the model is not working, and then try the next one.
     * Only when the wrong is about the model.(See [aboutTheModel]):「Your API key is not supported for this endpoint* And that's what they say * Key,
     * Still handed over to the caller for processing according to the status code (403 is a Key problem, the entire save is still blocked).
     */
    private val ENDPOINT_MISMATCH = listOf(
        "unsupported_model",
        "must be called via",
        "only supported in v1/",
        "not supported for this endpoint",
        "unsupported for this endpoint",
    )

    /** Say "Model...disappeared / offline": simply that deprecated may be abandoned by a parameter, but only if it is linked to model. */
    private val MODEL_RETIRED = Regex("""\bmodels?\b[^;,\n]{0,80}?\b(?:is|has been|was)\s+(?:deprecated|retired)|\bdeprecated\s+models?\b""")

    /** 429 states that the amount of this account on this model is zero: it counts to `limit: 0`, `"quotaValue": "0"`, or it is not explicitly free of charge. */
    private val QUOTA_ZERO = Regex(
        """\blimit\s*:\s*0(?![\d.])|"quotavalue"\s*:\s*"?0"?\s*[,}]|(?:doesn't|does not|don't|do not) have (?:a |any )?free quota tier|has no free quota tier""",
    )

    private val NOT_FOUND = listOf(
        "model_not_found", "model not found", "model does not exist", "model not exist", "no such model", "unknown model",
        "not found for api version", "model does not exist", "model not found",
    )

    /** [model] is the requested model name. */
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

    /** The error reported refers to the model itself: mention model (including `unsupported_model`, `"param":"model"`), or directly click on the requested model name in the original words. */
    private fun aboutTheModel(lower: String, body: String, model: String): Boolean =
        "model" in lower || (model.isNotBlank() && model.lowercase() in (said(body) ?: body).lowercase())

    /** Original words from the server: ([said]) in JSON is either JSON or the entire paragraph; if it is too long, it is truncated ([clip]). */
    internal fun detail(body: String): String = clip(said(body) ?: body)

    /** Same as [detail], but as long as the original words in JSON: not JSON (the HTML page and empty content returned by the reverse proxy when the address is incorrect) will be empty. */
    internal fun jsonDetail(body: String): String = said(body)?.let(::clip).orEmpty()

    /** Remove the trail.;More than [DETAIL_MAX] Shortness,At the end, add the word "...",I can see there's more behind. */
    internal fun clip(text: String): String =
        text.trim().let { if (it.length <= DETAIL_MAX) it else it.takeWhole(DETAIL_MAX).trimEnd() + "…" }

    /** `error.message`, `error` (when it is a string), `message`, `msg`, `detail`; in the JSON object (some services return an array, take the first one) are not null. */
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
