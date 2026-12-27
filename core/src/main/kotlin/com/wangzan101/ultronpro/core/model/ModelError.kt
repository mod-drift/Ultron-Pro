package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.ProxyFailure

sealed class ModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth : ModelError("API Key is invalid or lacks permission")
    /**
     * The value in the request header contains characters rejected by OkHttp (line breaks, other control characters, non-ASCII). Thrown before calling `header()`,
     * Avoid dismissing the process when constructing a Request [IllegalArgumentException]. The original text in the message doesn't lead the way, so you don't accidentally get Key into the log.
     * [header] is just the name of a head.
     */
    class IllegalHeader(val header: String) : ModelError("The request header contains unusable characters")
    class QuotaExceeded : ModelError("The quota has been exhausted")
    /**
     * Active capabilities today (local calendar days, total by providers) reported usage reaching their own budget; No requests were made.
     * When [byCalls] is true, it reaches the upper limit of the number of requests, [limit], [[used] is the number of requests; Otherwise, it is a token.
     * It only appears in the background calls of active capabilities, and the caller should quietly stop and not treat it as a failed user task. See [com.wangzan101.ultronpro.core.model.usage.ProactiveBudget].
     */
    class ProactiveBudgetExceeded(val limit: Long, val used: Long, val byCalls: Boolean = false) : ModelError("Proactive capabilities have exhausted today's budget")
    class RateLimited(val retryAfterMs: Long?) : ModelError("Requests are too frequent, please try again later")
    class ContextTooLong : ModelError("Conversation content exceeds the model's context length")
    /**
     * The service provider does not have this model (or the address is incorrect, and the requested interface does not exist); [model] is the requested model name, which is null when unknown.
     * [detail] is the original (truncated) in the server-side JSON error report, not empty: gateway and relay services will use 404 to describe other situations (for example, their upstream model is unavailable at this time),
     * You can tell which one is by reading the original words.
     */
    class ModelNotFound(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "The model cannot be found" else "Model \"$model\" not found")
    /**
     * The service provider has this model, but the account cannot be used (not activated, no permissions, not purchased); [detail] is the server's original speech (truncated), not null.
     * You have to switch to a different model or activate it in the service provider's backend; retrying won't help. See [ModelAccessErrors].
     * [status] is the HTTP status returned upstream (unknown to 0): 429 means this account has zero limits on this model, 403 means the account is not enabled or has no permissions.
     * Both are calculated by account; possibly using another key from the same service provider (possibly a different account) might work, see [keyRejectionOf].
     */
    class ModelNotAvailable(val model: String = "", val detail: String = "", val status: Int = 0) :
        ModelError(if (model.isEmpty()) "This account cannot use this model (not activated or not authorized)." else "This account cannot use the model \"$model\" (not activated or not authorized).")
    /** The server explicitly states that this model does not support tool calls (requests with tools are denied). ULTRON-PRO relies on tools to get the job done; it can't be the main model. */
    class ToolsUnsupported(val model: String = "") :
        ModelError(if (model.isEmpty()) "This model does not support invoking tools" else "Model \"$model\" does not support invoking tools")
    class Network(cause: Throwable? = null) : ModelError("Network connection failed", cause)
    /**
     * When using a network proxy, the error in the proxy section (unable to connect to the proxy or the proxy rejecting account and password) is not the service provider's fault. See [com.wangzan101.ultronpro.core.net.NetProxy].
     */
    class Proxy(val failure: ProxyFailure, cause: Throwable? = null) : ModelError(
        when (failure) {
            ProxyFailure.Unreachable -> "Unable to connect to the network proxy"
            ProxyFailure.AuthFailed -> "The network proxy rejected the account or password"
        },
        cause,
    )
    /**
     * The streaming reply is closed before it finishes (no end marker or reason for ending), usually due to a gateway, agent idle timeout, or network switch interrupting the connection.
     * If the reply is incomplete or unusable, resending the same request usually works; Unrelated to interface configuration.
     */
    class StreamCut : ModelError("Before the reply was finished, the connection was disconnected")
    /** [detail] Preserve the service provider's error reporting original speech: classify under Server for switching, and refer the original voice to connection detection and other diagnostic scenarios (MK-1, Batch 2). */
    class Server(val status: Int, val detail: String? = null) : ModelError(
        "Model service error (HTTP $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ":" + it.take(200) } ?: ""),
    )
    class ContentRefused : ModelError("The model refuses to process this content")
    /** The server explicitly refuses to think with intensity parameters: keep the server's original speech, guide the switch to a new level, and do not mistakenly report it as an address or interface error. */
    class ReasoningEffortRejected(val detail: String) : ModelError("The model does not accept the chosen intensity of thought")
    class ServiceTierRejected(val detail: String) : ModelError("OpenAI does not accept the selected response speed")
    /** The quota for other apps in the ChatGPT package has reached its limit: no retrys, waiting for the quota to be restored or model switched. */
    class ChatGptLimitReached : ModelError("ChatGPT has run out of credit")
    /** This ChatGPT account cannot be used within other apps using the package limit (plan incompatibility, region or account policy not allowed): no retry. */
    class ChatGptNotEligible(val detail: String = "") :
        ModelError(if (detail.isEmpty()) "This account cannot use ChatGPT credit in other apps" else "This account cannot use ChatGPT in other apps: $detail")
    /** If login is invalid (renewed token denied, or user disconnects from the app in their account), you need to log in again. [account] is the login of which company (the name on the interface). */
    class SignInExpired(val account: String = "ChatGPT") : ModelError("Login has expired. Please log in again")
    /**
     * The interface logged in with an account (such as xAI) returns to HTTP 403: login was successful, but the subscription level cannot be adjusted to this interface. No retrying;
     * You need to switch to this company's API Key. [account] is which company? [[detail] is the server's original phrase (truncated), not empty.
     */
    class AccountPlanNotAllowed(val account: String, val detail: String = "") :
        ModelError("Your ${account} subscription tier cannot use this interface")
    /**
     * The reply is hard to understand. [inStream] If the stream really fails during reply (frame is not valid JSON, successful response but no content, tool call stream missing name or number):
     * Occasional bad frames or empty traffic from the relay or service provider are just as temporary. Resending the same request usually does, retrying the same path and retrying once exhausted is replaced with backup
     * (See [ModelErrors.streamFault]) If the entire reply format does not match (non-streamed or not event flow at all), it is deterministic and does not retry.
     */
    class BadResponse(val detail: String = "", cause: Throwable? = null, val inStream: Boolean = false) :
        ModelError(if (detail.isEmpty()) "The model returned content that could not be parsed" else "The model returned unresolved content: $detail", cause) {
        /** The same error is recorded as egressing during the flow equation. */
        fun inStream(): BadResponse = if (inStream) this else BadResponse(detail, cause, inStream = true)
    }
    /**
     * The entire main model chain has been tried and all failed. (MK-1 Batch 2): [primary] is the original error of the main model, and the failure narrative is mainly attributed to it;
     * [entries] Remember each model in the order of attempts (name, mistakes it made), with the main model itself being the first one. Task/Daily Budget errors do not cover this layer; hand them over as-is.
     */
    class ChainFailed(val primary: ModelError, val entries: List<Pair<String, ModelError>>) :
        ModelError(primary.message.orEmpty())

    /** No available members in the model group: all disabled, capability mismatch, cooldown, or limit. [detail] Specify which category it is, excluding content. */
    class GroupUnavailable(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Model group \"$group\" has no available models" else "Model group \"$group\" has no available models: $detail")

    /** All members in the model group have reached the quota. */
    class GroupExhausted(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "All models in the model group \"$group\" have reached the quota" else "All models in the model group \"$group\" have reached the limit: $detail")
}

/** Common judgment of error classification: which errors are temporary; it might be better to send the same request later. */
object ModelErrors {
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network -> true
        is ModelError.StreamCut, is ModelError.BadResponse -> streamFault(e)
        is ModelError.Server -> e.status in 500..599
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> false
    }

    /**
     * This time, the stream reply itself is broken: it disconnects midway ([ModelError.StreamCut]), or it receives unreadable content ([ModelError.BadResponse.inStream]).
     * Retrying, swapping for backup, and circuit breaker all treat these two as the same category.
     */
    fun streamFault(e: Throwable): Boolean = e is ModelError.StreamCut || (e is ModelError.BadResponse && e.inStream)
}
