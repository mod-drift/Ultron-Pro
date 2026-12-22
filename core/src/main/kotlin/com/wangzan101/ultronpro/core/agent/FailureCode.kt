package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.net.ProxyFailure
import com.wangzan101.ultronpro.core.safety.guard.GuardCode

/**
 * Failed to generate a job、Reason for discontinuation:Structured Codes with Parameters,Interface by code to retrieve local scripts(app It's... `localizeTaskFailure`)。
 * core Do not select languages for the interface;[FailureTexts] It's an interface translation.,It's not.(Command line evaluation、Single measure)Time [fallback] Chinese。
 * Serviceend original in arguments、Model Name、The service provider's name is the same.,No translation。
 */
sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    /** Ending progress complete,The model didn't give the results.。 */
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    /** No, it's not. [ModelError] The model calls abnormally.;[detail] It's an anomaly.。 */
    data class ModelException(val detail: String) : FailureCode
    /** Guards, stop.;[code] It's the guard code.(Show it. wire Synchronising folder),[why] It's a note.。 */
    data class GuardStop(val code: GuardCode, val why: GuardWhy) : FailureCode

    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data object ProactiveBudget : FailureCode
    /** [detail] It's the service language.(End of period removed),No empty;[model] I don't know.。 */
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
    /** [detail] De-sensitized.、Get off the web.;There is no original words to display as null。 */
    data class Server(val status: Int, val detail: String?) : FailureCode
    data object StreamCut : FailureCode
    /** [detail] It's the original description of the failure.,No empty。 */
    data class BadResponse(val detail: String, val inStream: Boolean) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String) : FailureCode
    data class SignInExpired(val account: String) : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String) : FailureCode
    /** The whole support chain failed.:[primary] It's the failure of the main model.,[trail] Write every model in the order of attempt。 */
    data class ChainFailed(val primary: FailureCode, val trail: List<ChainLink>) : FailureCode
    data class GroupUnavailable(val group: String, val detail: String) : FailureCode
    data class GroupExhausted(val group: String, val detail: String) : FailureCode

    /** Cancel in Run Record、End of abnormal interruption statement。 */
    data object Cancelled : FailureCode
    data object Aborted : FailureCode

    companion object {
        /** Model error corresponding failure code。 */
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

/** A link in the chain of aid.:[tag] It's a status code or a bad name.(Like「HTTP 429」「network」),[summary] It's the wrong line of words.(Diagnosis)。 */
data class ChainLink(val name: String, val tag: String, val summary: String)

/** The guard's calling for a stop.。 */
enum class GuardWhy { NoProgressUnresponsive, NoProgress, Circling, ReadLoop, TooManyFailures, SandboxLoop }

/** Failed code → Text。Interface Starter Load [localized](Fetch resources by interface language);I don't have it in Chinese. [fallback]。 */
object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)

    /** The failed ending of the coded ending,Description given in current language。 */
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    /** No Chinese translation for the interface.(Command line evaluation、Press it.)。 */
    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit -> "Achieved ${code.maxSteps} Step limit,Mission not completed。"
        FailureCode.CloseoutNoResult -> "Mission progress is complete.,But the model didn't give the results.。"
        is FailureCode.NoNewData -> "Continuous ${code.limit} No new data read again,Task stopped。"
        FailureCode.NoAnswer -> "The model stopped working.,No answer.。"
        FailureCode.ToolCallAsText -> "The model tool call is not recognized by the service,It's back as text.,Could not close temporary folder: %s。"
        is FailureCode.ModelException -> "Model Call Abnormal:${code.detail}"
        is FailureCode.GuardStop -> "Stopped safely(${code.code.wire}):${guardWhy(code.why)}。"
        FailureCode.ModelAuth -> "Model service denied the request.:API Key Invalid or no permission。Please check in the settings. API Key Correct or not、Right to use the model。"
        FailureCode.IllegalHeader -> "API Key Contains unserviceable characters。Please set up › Only the key itself is attached to the model，No instructions、Line or Face。"
        FailureCode.QuotaExceeded -> "Model account level exhausted,Check the balance or the package of the service provider's account.。"
        FailureCode.ProactiveBudget -> "Active capacity reached today ' s budget ceiling。Local date will be automatically restored after change。"
        is FailureCode.ModelNotFound -> {
            // 404 It's not necessarily the wrong model name.(The address is not right.,Or gateway.、The other thing the transit service said.):When you say it, you say it.,Do not assume that the model does not exist
            val check = if (code.model.isEmpty()) "Please go to Settings › Model check model name and Base URL Correct?。"
                else "To set it up. › Model,Check Model Name(To fill in the complete model ID,Like what? Gemini The model name is similar gemini-flash-latest)Or switch to the corresponding preset.。"
            when {
                code.detail.isNotEmpty() ->
                    (if (code.model.isEmpty()) "" else "Call Model「${code.model}」Time") +
                        "Service response：${code.detail}。Maybe it's not the same model.，Or the service is not available for the time being.。$check"
                code.model.isEmpty() -> "No model found.,$check"
                else -> "Model「${code.model}」There's no such thing as a service provider.。$check"
            }
        }
        is FailureCode.ModelNotAvailable ->
            "Model「${code.model.ifEmpty { "Current Model" }}」This account is not open or has no access.。To set it up. › Model for a model.，Or start at the service provider.。"
        is FailureCode.ToolsUnsupported ->
            "Model「${code.model.ifEmpty { "Current Model" }}」Caller Not Supported,UltronPro You have to work with tools.。To set it up. › Model for a model that calls the tool。"
        FailureCode.ContextTooLong -> "The dialogue content exceeds the context length of the model,Please use a longer model.,Or to reduce the task.。"
        FailureCode.ContentRefused -> "Model refuses to process this content,Please adjust the job description or a model.。"
        is FailureCode.ReasoningEffortRejected ->
            "Models don't accept the thought intensity of the selection。Service response：${code.detail}。Please go to Settings › Model,Change the intensity of thinking to default or service-supported slots。"
        is FailureCode.ServiceTierRejected ->
            "OpenAI Not accept the response speed selected。" +
                (if (code.detail.isEmpty()) "" else "Service response：${code.detail}。") +
                "Please go to Settings › Model › Service provider，Open this model，Change response speed to default or other available slots。"
        FailureCode.ModelRateLimited -> "Model service limit,I'm still asking too often after I try again.。Please try again later.,or check the frequency limits of the account。"
        FailureCode.Network -> "Connection Model Service Failed,It still doesn't work after a retest.。Check the network and... Base URL。"
        FailureCode.ProxyUnreachable ->
            "I can't get a network agent.,Or the agent didn't forward the request.,It still doesn't work after a retest.。Check if the agent is open.、Settings › Network agent is the address and port of the entry correct?;Empty it when no agent is needed.。"
        FailureCode.ProxyAuthFailed -> "Network agent rejected account number or password(HTTP 407)。Please set up › Network agent Check username and password in proxy address。"
        is FailureCode.Server ->
            if (code.detail != null) "Model service error(HTTP ${code.status}: ${code.detail}),Please try again later.。"
            else "Model service error(HTTP ${code.status}),Please try again later.。"
        FailureCode.StreamCut ->
            "The model's not over yet.,The connection was cut up upstream.,It's still the same after the retest.。The common cause is the network's unstable.,Or transit services、The gateway's free too short.(Models are easy to meet when they're thinking for a long time.)。Please try again later.。"
        is FailureCode.BadResponse -> {
            val head = if (code.detail.isEmpty()) "Model returns undecipherable content" else "Model returns undecipherable content: ${code.detail}"
            if (code.inStream) "$head。This is a mistake in the flow of the model's response.,It's still the same after the retest.,Mostly transit services or service providers are temporarily mistaken.。Please try again later.,Or a model.。"
            else "$head。Check it out. Base URL Matches with interface type。"
        }
        FailureCode.ChatGptLimitReached ->
            "ChatGPT We're out of stock.,Try again later.。The amount of use can be used ChatGPT Settings › Usage(chatgpt.com/settings/usage)View;Plus Every 5 Hours and other ChatGPT Login App Shared。Or you can change a model.。"
        is FailureCode.ChatGptNotEligible ->
            "This account cannot be in the other accounts. App Inline ChatGPT Amount(Yes. Plus or Pro,And the area and account settings allow)。${if (code.detail.isEmpty()) "" else "Service-end description:${code.detail}。"}We can change the model.。"
        is FailureCode.SignInExpired -> "${code.account} Login invalid,Please set up › Reuse in the model ${code.account} Login。"
        is FailureCode.AccountPlanNotAllowed ->
            "Yours. ${code.account} Subscriptions cannot be used with this interface(HTTP 403)。${if (code.detail.isEmpty()) "" else "Service-end description:${code.detail}。"}It's a good change. ${code.account} It's... API Key,Or set up › Change the model.。"
        is FailureCode.ChainFailed -> {
            // Main message is the original error of the main model.,State code and a line summary for each model in the chain(MK-1 I'm sorry. 2 Batch)
            val trail = code.trail.joinToString("；") { "「${it.name}」${it.tag}：${it.summary}" }
            fallback(code.primary) + "This mission has tried the whole support chain.，Failed All：$trail。"
        }
        is FailureCode.GroupUnavailable ->
            "Model Group「${code.group}」No models available${if (code.detail.isEmpty()) "" else "(${code.detail})"}。Please go to Settings › Enable model inspection group members、Is that right?,Or try again later.。"
        is FailureCode.GroupExhausted ->
            "Model Group「${code.group}」The models are up to their limit.${if (code.detail.isEmpty()) "" else "(${code.detail})"}。Please try or adjust the group settings later。"
        FailureCode.Cancelled -> "Canceled"
        FailureCode.Aborted -> "Mission aborted."
    }

    private fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgressUnresponsive -> "Controls that cannot be read,And the clicks and slides didn't respond.,The application may not respond. UltronPro Automation of the"
        GuardWhy.NoProgress -> "The image hasn't changed since the operation."
        GuardWhy.Circling -> "I'm going back to the same interfaces.,There's been no new developments."
        GuardWhy.ReadLoop -> "Page unchanged,I can't read what I'm looking for."
        GuardWhy.TooManyFailures -> "Operation failed continuously"
        GuardWhy.SandboxLoop -> "The same order has failed to repeat as it is."
    }
}

/** Short tags for each error in the chain failure record:A denture of writing. HTTP Status Code,The rest of you write the bad name.。 */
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

/** Service End Words in Sentence:Take off the last stop.(I brought it from the original.),And then you can add the sentence to the end.;Blank Number(Short cut.「…」、「...」)Don't move.。 */
private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
