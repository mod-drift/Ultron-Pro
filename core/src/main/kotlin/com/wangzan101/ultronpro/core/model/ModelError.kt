package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.net.ProxyFailure

sealed class ModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth : ModelError("API Key invalid or not authorized")
    /**
     * The value of the request header contains characters rejected by OkHttp (newline, other control characters, non-ASCII). Thrown before calling `header()`,
     * Avoid [IllegalArgumentException] to kill the process when constructing Request. The original text without a header in the message avoids entering the Key into the log.
     * [header] is just the name of the header.
     */
    class IllegalHeader(val header: String) : ModelError("The request header contains unserviceable characters")
    class QuotaExceeded : ModelError("Amount used out")
    /**
     * The reported usage of the active capability today (local calendar day, totaled by all service providers) reaches its own budget; no request is issued.
     * When [byCalls] is true, it is the upper limit of the number of requests, [limit] and [used] are the times; otherwise it is Token.
     * It will only appear in background calls of active capabilities. The caller should stop quietly and not prompt the user as a failure of the task. See [com.wangzan101.ultronpro.core.model.usage.ProactiveBudget].
     */
    class ProactiveBudgetExceeded(val limit: Long, val used: Long, val byCalls: Boolean = false) : ModelError("The budget for the initiative is running out today")
    class RateLimited(val retryAfterMs: Long?) : ModelError("Requesting too often. Please try again later")
    class ContextTooLong : ModelError("Dialogue content beyond the context of the model")
    /**
     * The service provider does not have this model (or the address is wrong and the requested interface does not exist); [model] is the requested model name, and is empty if it is not known.
     * [detail] is the original text (truncated) in the JSON error report on the server side, if not empty: the gateway and transit service will also use 404 to indicate other situations (for example, its upstream model is not available at the moment),
     * You can tell which one it is by reading the original words.
     */
    class ModelNotFound(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "No model found" else "No model \"$model\" found")
    /**
     * The service provider has this model, but this account cannot be used (no activation, no permissions, no purchase); [detail] is the original words of the server (truncated), if not, it is empty.
     * It's not working. See [ModelAccessErrors].
     * [status] is the HTTP status returned by the upstream (I don’t know if it is 0): 429 means that the account has a limit of zero on this model, 403 means that the account has not been activated or has no permissions.
     * Both of these are calculated based on the account. It may be enough to change to another Key from the same service provider (maybe another account), see [keyRejectionOf].
     */
    class ModelNotAvailable(val model: String = "", val detail: String = "", val status: Int = 0) :
        ModelError(if (model.isEmpty()) "This account doesn't use the model" else "This account doesn't use the model \"$model.\"")
    /** The server clearly states that this model does not support calling tools (requests with tools are rejected). ULTRON-PRO relies on tools to work, it cannot be used as a master model. */
    class ToolsUnsupported(val model: String = "") :
        ModelError(if (model.isEmpty()) "The model does not support call tools" else "Model $model does not support caller")
    class Network(cause: Throwable? = null) : ModelError("Network connection failed", cause)
    /**
     * When using an online proxy, an error occurs on the proxy side (the proxy cannot be connected, or the proxy rejects the account and password), which is not a problem with the service provider. See [com.wangzan101.ultronpro.core.net.NetProxy].
     */
    class Proxy(val failure: ProxyFailure, cause: Throwable? = null) : ModelError(
        when (failure) {
            ProxyFailure.Unreachable -> "I can't get a network agent"
            ProxyFailure.AuthFailed -> "Network agent rejected account number or password"
        },
        cause,
    )
    /**
     * The connection is closed before the streaming reply ends (there is no end mark and no end reason): most likely the gateway, agent idle timeout or network switching on the way cuts off the connection.
     * If the reply is incomplete and cannot be used, it is usually enough to resend the same request; it has nothing to do with the interface configuration.
     */
    class StreamCut : ModelError("The connection was broken before the answer was completed")
    /** [detail] Keep the original error message of the service provider: the classification is returned to Server for switching, and the original message is used for diagnosis scenarios such as connection detection (MK-1 Batch 2). */
    class Server(val status: Int, val detail: String? = null) : ModelError(
        "Error in model service (HTTP $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ":" + it.take(200) } ?: ""),
    )
    class ContentRefused : ModelError("Model refuses to process this content")
    /** The server explicitly rejects the thinking intensity parameter: retain the original words of the server, guide the gear change, and cannot mistakenly report it as an address or interface error. */
    class ReasoningEffortRejected(val detail: String) : ModelError("Models don't accept the thought intensity of the selection")
    class ServiceTierRejected(val detail: String) : ModelError("OpenAI does not accept the response speed selected")
    /** The quota of the ChatGPT package for other apps has reached the upper limit: do not try again, wait for the quota to be restored or change the model. */
    class ChatGptLimitReached : ModelError("ChatGPT. We're out of the line")
    /** This ChatGPT account cannot use the package quota in other apps (package does not match, region or account policy does not allow): do not retry. */
    class ChatGptNotEligible(val detail: String = "") :
        ModelError(if (detail.isEmpty()) "This account cannot be used in other App lines" else "This account cannot be used in other App lines: $detail")
    /** The login has expired (the new token was refused, or the user disconnected the app from the account), you need to log in again. [account] Which company you are logged in to (name on the interface). */
    class SignInExpired(val account: String = "ChatGPT") : ModelError("Login is invalid. Please re-enter")
    /**
     * The interface that is logged in with an account (such as xAI) returns HTTP 403: The login is successful, but this subscription level cannot adjust this interface. Do not retry;
     * Use this API Key instead. [account] is which company, [detail] is the original words from the server (truncated), if not empty.
     */
    class AccountPlanNotAllowed(val account: String, val detail: String = "") :
        ModelError("Your ${account} subscription is not available on this interface")
    /**
     * Answer the question. [inStream] is broken in the flow of the response. (The frame is not valid JSON, the successful response is not content, the tool calls the stream missing name or number):
     * Occasional bad frames and empty streams caused by the relay or service provider are temporary like [StreamCut]. It is usually fine to resend the same request. Retry the same path and switch to backup when the retries are exhausted.
     * (see [ModelErrors.streamFault]). The entire response does not conform to the format (not streaming, or is not an event stream at all) and is deterministic and will not be retried.
     */
    class BadResponse(val detail: String = "", cause: Throwable? = null, val inStream: Boolean = false) :
        ModelError(if (detail.isEmpty()) "Model returns undecipherable content" else "Model returns undeconstructable content: $detail", cause) {
        /** The same error is recorded as occurring during streaming. */
        fun inStream(): BadResponse = if (inStream) this else BadResponse(detail, cause, inStream = true)
    }
    /**
     * The entire main model chain has been tried and all failed (MK-1 batch 2): [primary] is the initial error of the main model, and the failure statement is based on it;
     * [entries] Remember each model (name, errors it made) in order of attempts, with the main model itself being the first. Task/daily budget errors do not include this layer and are handed over as is.
     */
    class ChainFailed(val primary: ModelError, val entries: List<Pair<String, ModelError>>) :
        ModelError(primary.message.orEmpty())

    /** There are no available members in the model group: all disabled, ability incompatible, cooldown or quota. [detail] Indicate which category it is, without content. */
    class GroupUnavailable(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Model Group \"$group\" has no available model" else "Model group \"$group\" has no model available: KK1KT")

    /** All members in the model group have reached the limit. */
    class GroupExhausted(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "The model group \"$group\" has reached the limit" else "The model group \"$group\" has reached its limit:")
}

/** Common judgment of error classification: which errors are temporary, it may be better to send the same request later. */
object ModelErrors {
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network -> true
        is ModelError.StreamCut, is ModelError.BadResponse -> streamFault(e)
        is ModelError.Server -> e.status in 500..599
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> false
    }

    /**
     * This time the streaming reply itself is broken: it is disconnected on the way ([ModelError.StreamCut]), or unreadable content is received on the way ([ModelError.BadResponse.inStream]).
     * Retry, backup, and circuit breaker treat these two as the same category.
     */
    fun streamFault(e: Throwable): Boolean = e is ModelError.StreamCut || (e is ModelError.BadResponse && e.inStream)
}
