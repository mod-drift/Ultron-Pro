package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.time.Instant

/** The purpose for which a call is issued. [key] is recorded in storage; unrecognized keys (written in later versions) are read as [Other]. */
enum class UsagePurpose(val key: String) {
    Main("main"), Vision("vision"), Light("light"), Other("other"), Proactive("proactive");

    companion object {
        fun of(role: ModelRole): UsagePurpose = when (role) {
            ModelRole.Main -> Main
            ModelRole.Vision -> Vision
            ModelRole.Light -> Light
        }

        fun of(key: String): UsagePurpose = entries.firstOrNull { it.key == key } ?: Other
    }
}

/** Whose model does it belong to and for what purpose is it built: bring it as is when recording the usage. [providerName] is the name of the service provider when building the model (the service provider will be retained even if it is deleted). */
data class UsageSource(
    val providerId: String, val providerName: String, val model: String, val purpose: UsagePurpose,
    /** The service provider that took the model valued it (see [Tariffs]); there was no price for null. */
    val tariff: Tariff? = null,
)

/**
 * The result of a logical call: [usage] is null, which means that the service provider did not report the usage (or the call failed), and the token is not evaluated.
 * [httpAttempts] is the number of requests for reasoning actually made this time; the two-parameter form is reserved for observers who do not care about the number of requests.
 */
fun interface UsageSink {
    fun record(source: UsageSource, usage: Usage?)

    fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) = record(source, usage)
}

/**
 * Add measurement to the model: every time [ChatModel.complete] (and the paragraph-by-paragraph section) ends, a token will be recorded. If it is successful, a token will be recorded.
 * Each HTTP request resent by the adapter for compatible services is counted, and the final reply token is only recorded once; local failures that do not send requests are not counted as HTTP requests.
 * Transparent to the caller: the name and capabilities remain the same, exceptions are thrown as they are, and callbacks are made as usual. The original model supports text by paragraph, and the set one also supports it.
 * Errors in the accounting itself will not affect the call.
 */
fun ChatModel.metered(
    source: UsageSource, sink: UsageSink,
    /**
     * Adjusted before the adapter sends another request in the same call (compatible with retry and resend after refreshing the token), the second parameter is the number of requests that have been sent in this call——
     * They will not be recorded into the ledger until the end of this call. The caller who sets the upper limit on the number of times will have to add them himself. If it is thrown, it will not be sent again, and this call ends with this error.
     */
    beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> },
    beforeCall: (UsageSource) -> Unit = {},
): ChatModel =
    if (this is StreamingChatModel) MeteredStreamingModel(this, source, sink, beforeCall, beforeRetry)
    else MeteredModel(this, source, sink, beforeCall, beforeRetry)

private open class MeteredModel(
    private val inner: ChatModel,
    protected val source: UsageSource,
    protected val sink: UsageSink,
    private val beforeCall: (UsageSource) -> Unit,
    private val beforeRetry: (UsageSource, Int) -> Unit,
) : ChatModel {
    override val capabilities get() = inner.capabilities
    override val name: String get() = inner.name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        counted(system, messages, tools) { inner.complete(system, messages, tools) }

    protected suspend fun counted(system: String, messages: List<Message>, tools: List<ToolSpec>, call: suspend () -> ModelReply): ModelReply {
        // Called in one operation, also recorded in this operation (see RunUsageTally)
        val context = currentCoroutineContext()
        val tally = context[RunUsageTally]
        val conversation = context[ConversationMeter]
        beforeCall(source)
        val step = context[ConversationMeter.MainRequest]?.step
        if (step != null && conversation != null) {
            runCatching { conversation.request(RequestComposition.estimate(name, step, capabilities.contextTokens, system, tools, messages)) }
        }
        val attempts = ModelHttpAttempts { started -> beforeRetry(source, started) }
        val startedAt = tally?.cost?.let { Instant.now() }
        val reply = try {
            withContext(attempts) { call() }
        } catch (e: Throwable) {
            runCatching { conversation?.record(null, attempts.started) }
            note(null, tally, attempts.started, startedAt)
            throw e
        }
        runCatching { conversation?.record(reply.usage, attempts.started) }
        note(reply.usage, tally, attempts.started, startedAt)
        return reply
    }

    private fun note(usage: Usage?, tally: RunUsageTally?, httpAttempts: Int, startedAt: Instant?) {
        runCatching { sink.record(source, usage, httpAttempts) }
        tally?.add(usage, httpAttempts)
        if (startedAt != null) tally?.cost?.add(source.tariff, source.model, startedAt, usage, httpAttempts)
    }
}

private class MeteredStreamingModel(
    private val inner: StreamingChatModel,
    source: UsageSource,
    sink: UsageSink,
    beforeCall: (UsageSource) -> Unit,
    beforeRetry: (UsageSource, Int) -> Unit,
) : MeteredModel(inner, source, sink, beforeCall, beforeRetry), StreamingChatModel {
    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply = counted(system, messages, tools) { inner.completeStreaming(system, messages, tools, onText) }
}
