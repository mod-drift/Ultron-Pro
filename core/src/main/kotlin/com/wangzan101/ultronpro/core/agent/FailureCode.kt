package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.net.ProxyFailure
import com.wangzan101.ultronpro.core.safety.guard.GuardCode

/**
 * Reasons for program-generated task failure or stoppage: structured code plus parameters, interface takes localized copy by code (app `localizeTaskFailure`).
 * Core does not select the language for the interface; [FailureTexts] is the translation installed in the interface; if not installed (command line reviews, single tests), use [fallback] Chinese.
 * The server name, model name, and provider name in the parameters are kept as they are, without translation.
 */
sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    /** By the time of wrapping, progress was complete, but the model had not given a result. */
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    /** Model call exceptions that are not [ModelError]; [detail] is the original exception. */
    data class ModelException(val detail: String) : FailureCode
    /** The guards called for a stop; [code] is the guard's code (displaying its wire name), and [why] is the description. */
    data class GuardStop(val code: GuardCode, val why: GuardWhy) : FailureCode

    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data object ProactiveBudget : FailureCode
    /** [detail] is the server's original speech (with the final period removed), not empty; [model] Unknown is empty. */
    data class ModelNotFound(val model: String, val detail: String) : FailureCode
    data class ModelNotAvailable(val model: String) : FailureCode
    data class ToolsUnsupported(val model: String) : FailureCode
    data object ContextTooLong : FailureCode
    data object ContentRefused : FailureCode
    data class ReasoningEffortRejected(val detail: String) : FailureCode
    data class ServiceTierRejected(val detail: String) : FailureCode
    data object ModelRateLimited : FailureCode
    data object Network : FailureCode
    data object ProxyUnreachable : FailureCode
    data object ProxyAuthFailed : FailureCode
    /** [detail] Desensitized, webpage removed; No visible original words are null. */
    data class Server(val status: Int, val detail: String?) : FailureCode
    data object StreamCut : FailureCode
    /** [detail] is the original statement indicating the parsing failed; it is not empty. */
    data class BadResponse(val detail: String, val inStream: Boolean) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String) : FailureCode
    data class SignInExpired(val account: String) : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String) : FailureCode
    /** The entire backup chain fails: [primary] indicates the main model's failure, [trail] records each model in the order of attempts. */
    data class ChainFailed(val primary: FailureCode, val trail: List<ChainLink>) : FailureCode
    data class GroupUnavailable(val group: String, val detail: String) : FailureCode
    data class GroupExhausted(val group: String, val detail: String) : FailureCode

    /** End notes for cancellations or abnormal interrupts in the runtime log. */
    data object Cancelled : FailureCode
    data object Aborted : FailureCode

    companion object {
        /** The failure code corresponding to the model error. */
        fun of(e: ModelError): FailureCode = when (e) {
            is ModelError.Auth -> ModelAuth
            is ModelError.IllegalHeader -> IllegalHeader
            is ModelError.QuotaExceeded -> QuotaExceeded
            is ModelError.ProactiveBudgetExceeded -> ProactiveBudget
            is ModelError.ModelNotFound -> ModelNotFound(e.model, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ModelNotAvailable -> ModelNotAvailable(e.model)
            is ModelError.ToolsUnsupported -> ToolsUnsupported(e.model)
            is ModelError.ContextTooLong -> ContextTooLong
            is ModelError.ContentRefused -> ContentRefused
            is ModelError.ReasoningEffortRejected -> ReasoningEffortRejected(quoted(e.detail))
            is ModelError.ServiceTierRejected -> ServiceTierRejected(if (e.detail.isBlank()) "" else quoted(e.detail))
            is ModelError.RateLimited -> ModelRateLimited
            is ModelError.Network -> Network
            is ModelError.Proxy -> when (e.failure) {
                ProxyFailure.Unreachable -> ProxyUnreachable
                ProxyFailure.AuthFailed -> ProxyAuthFailed
            }
            is ModelError.Server -> Server(e.status, safeServerDetail(e.detail))
            is ModelError.StreamCut -> StreamCut
            is ModelError.BadResponse -> BadResponse(e.detail, e.inStream)
            is ModelError.ChatGptLimitReached -> ChatGptLimitReached
            is ModelError.ChatGptNotEligible -> ChatGptNotEligible(if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.SignInExpired -> SignInExpired(e.account)
            is ModelError.AccountPlanNotAllowed -> AccountPlanNotAllowed(e.account, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ChainFailed -> ChainFailed(of(e.primary), e.entries.map { (name, err) ->
                ChainLink(name, chainErrorTag(err), err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80))
            })
            is ModelError.GroupUnavailable -> GroupUnavailable(e.group, e.detail)
            is ModelError.GroupExhausted -> GroupExhausted(e.group, e.detail)
        }
    }
}

/** A link in the backup chain: [tag] is the status code or fault name (e.g., "HTTP 429" or "network"), [summary] is the exact line of the error (for diagnostic purposes). */
data class ChainLink(val name: String, val tag: String, val summary: String)

/** Explanation of the guard's stop. */
enum class GuardWhy { NoProgressUnresponsive, NoProgress, Circling, ReadLoop, TooManyFailures, SandboxLoop }

/** Failure code → text. When the interface starts, install [localized] (fetch resources according to interface language); When not installed, use Chinese [fallback]. */
object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)

    /** Failed outcomes with codes are provided in the current language. */
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    /** The Chinese language used for interface translation without installation (command line review, single test as it is). */
    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit -> "Reached ${code.maxSteps} step limit, task not completed."
        FailureCode.CloseoutNoResult -> "The task progress has been completed, but the model has not given a result."
        is FailureCode.NoNewData -> "No new data was read for ${code.limit} consecutive times, the task has stopped."
        FailureCode.NoAnswer -> "The model stopped operating and did not respond."
        FailureCode.ToolCallAsText -> "The model's tool call was not recognized by the server and returned as text and could not be executed."
        is FailureCode.ModelException -> "Model call exception: ${code.detail}"
        is FailureCode.GuardStop -> "Safely stopped ([${code.code.wire}):[${guardWhy(code.why)}."
        FailureCode.ModelAuth -> "The model service rejected the request: API Key is invalid or lacks permission. Please check in the settings whether the API Key is correctly entered and whether you have permission to use the model."
        FailureCode.IllegalHeader -> "API Key contains characters that cannot be used. Please paste only the key itself in Settings › Model, without any descriptions, line breaks, or emojis."
        FailureCode.QuotaExceeded -> "The model account limit has been exhausted; please check the balance or plan of the service provider's account."
        FailureCode.ProactiveBudget -> "Proactive capabilities have reached today's budget ceiling. Local date changes will automatically restore the date."
        is FailureCode.ModelNotFound -> {
            // 404 is not necessarily due to the wrong model name (address incorrect, or different cases from gateway or relay service): if there is an actual word, just say it as is; the model does not exist
            val check = if (code.model.isEmpty()) "Please go to Settings › Models to check that the model name and Base URL are correct."
                else "Go to Settings › Models, check the model name (fill in the full model ID, for example, Gemini's model name is similar to gemini-flash-latest) or use the corresponding preset."
            when {
                code.detail.isNotEmpty() ->
                    (if (code.model.isEmpty()) "" else "When calling model \"${code.model}\"") +
                        "Server reply: ${code.detail}. It could be the wrong model name, or the service side is temporarily unavailable. $check"
                code.model.isEmpty() -> "Model not found, $check"
                else -> "The model \"${code.model}\" does not exist with this service provider. $check"
            }
        }
        is FailureCode.ModelNotAvailable ->
            "The model \"${code.model.ifEmpty { "current model" }}\" account is either not activated or has no access to it. Go to Settings › Model To switch to another model, or activate it in the service provider's backend."
        is FailureCode.ToolsUnsupported ->
            "The model \"${code.model.ifEmpty { "current model" }}\" does not support calling tools; ULTRON-PRO relies on tools to get the job done. Go to Settings › Model Change to a model that calls the tool."
        FailureCode.ContextTooLong -> "If the conversation exceeds the model's context length, please switch to a model with a longer context or break down the task further."
        FailureCode.ContentRefused -> "The model refuses to process this content; please adjust the task description or switch to a different model."
        is FailureCode.ReasoningEffortRejected ->
            "The model does not accept the chosen intensity of thought. Server reply: ${code.detail}. Go to Settings › Models and set the thinking intensity to the default or server-supported level."
        is FailureCode.ServiceTierRejected ->
            "OpenAI does not accept the selected response speed." +
                (if (code.detail.isEmpty()) "" else "Server reply: ${code.detail}.") +
                "Please go to Settings › Models › Service Provider, open the model, and set the response speed to default or other available settings."
        FailureCode.ModelRateLimited -> "Model service throttling causes requests to be too frequent even after retrying. Please try again later, or check your account's call frequency limit."
        FailureCode.Network -> "Failed to connect to the model service, and after retrying, it remains unreachable. Please check the network and Base URL."
        FailureCode.ProxyUnreachable ->
            "Unable to connect to the network proxy, or the proxy did not forward the request, and even after retrying, the connection still fails. Please check whether the proxy is enabled and whether the address and port in Settings › Network Proxy are correct; Clear the proxy when it is not needed."
        FailureCode.ProxyAuthFailed -> "The network proxy rejected the account or password (HTTP 407). Please check the username and password in the proxy address under Settings › Network Proxies."
        is FailureCode.Server ->
            if (code.detail != null) "Model service error (HTTP ${code.status}: ${code.detail}), please try again later."
            else "Model service error (HTTP ${code.status}), please try again later."
        FailureCode.StreamCut ->
            "Before the model could finish replying, the connection was disconnected upstream, and the situation persisted even after retrying. Common causes include network instability or short idle timeouts for relay services and gateways (which the model can easily encounter when thinking for a long time). Please try again later."
        is FailureCode.BadResponse -> {
            val head = if (code.detail.isEmpty()) "The model returned content that could not be parsed" else "The model returned unresolved content: ${code.detail}"
            if (code.inStream) "$head。 This error occurs during the model's stream response, and even after retrying, it remains the same, most likely due to a temporary error by the relay service or the service provider. Please try again later, or switch to a different model."
            else "$head。 Please check whether the Base URL matches the interface type."
        }
        FailureCode.ChatGptLimitReached ->
            "ChatGPT will run out of credit and try again later. Usage can be viewed in ChatGPT Settings › Usage (chatgpt.com/settings/usage); Plus's 5-hour credit is shared with other apps logged in with ChatGPT. You can also start by changing the model."
        is FailureCode.ChatGptNotEligible ->
            "This account cannot use ChatGPT credit in other apps (requires Plus or Pro, and your region and account settings allow). ${if (code.detail.isEmpty()) "" else "Server message: ${code.detail}."} can be changed to a different model."
        is FailureCode.SignInExpired -> "${code.account} login has expired. Please log in again using [${code.account} in Settings › Models."
        is FailureCode.AccountPlanNotAllowed ->
            "Your ${code.account} subscription tier cannot use this interface (HTTP 403). ${if (code.detail.isEmpty()) "" else "Server message: ${code.detail}."} can be replaced with the API Key of ${code.account}, or changed to a different model in Settings › Models."
        is FailureCode.ChainFailed -> {
            // The main message is the initial error of the main model, followed by the status code and a summary line for each model in the entire chain (MK-1 Batch 2).
            val trail = code.trail.joinToString("；") { "「${it.name}」${it.tag}：${it.summary}" }
            fallback(code.primary) + "This task has tried the entire backup chain, but all failed: $trail."
        }
        is FailureCode.GroupUnavailable ->
            "Model group \"${code.group}\" has no available models [${if (code.detail.isEmpty()) "" else "(${code.detail})"}. Please go to Settings › Models to check whether group members are enabled, if capabilities are met, or try again later."
        is FailureCode.GroupExhausted ->
            "All models in the model group \"${code.group}\" have reached their quota [${if (code.detail.isEmpty()) "" else "(${code.detail})"}. Please try again later or adjust the group settings."
        FailureCode.Cancelled -> "Canceled"
        FailureCode.Aborted -> "Task exception interrupted"
    }

    private fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgressUnresponsive -> "Controls on this interface are unreadable, and clicking and swiping on the screen do not respond; the app may not respond to ULTRON-PRO's automated operations"
        GuardWhy.NoProgress -> "After multiple operations, the image remained unchanged"
        GuardWhy.Circling -> "Repeatedly returning to the same interfaces, there was no new progress"
        GuardWhy.ReadLoop -> "The page hasn't changed, and even after repeated reading, you can't figure out what you're looking for"
        GuardWhy.TooManyFailures -> "Operation fails consecutively"
        GuardWhy.SandboxLoop -> "The same command repeated as is still failed"
    }
}

/** For each error in the chain failure record, write the HTTP status code if recognized, and write the fault name for the rest. */
private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    else -> " ${RetryPolicy.label(e)}"
}

private fun safeServerDetail(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("<!", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<head", ignoreCase = true) ||
        trimmed.startsWith("<body", ignoreCase = true)
    ) return null
    val normalized = trimmed.replace(Regex("""\s+"""), " ")
    val masked = com.wangzan101.ultronpro.core.run.record.Redactor.text(normalized).trim()
    return masked.takeIf { it.isNotEmpty() }?.let(::quoted)
}

/** The original phrase on the server side quoted in the sentence: remove the last period (which comes with the original phrase), and replace it with its own period in the quoting sentence; Ellipsis (truncated "...", "...") remain unchanged. */
private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
