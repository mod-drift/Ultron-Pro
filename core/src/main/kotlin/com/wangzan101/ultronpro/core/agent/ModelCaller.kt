package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.run.trace.RunTrace
import com.wangzan101.ultronpro.core.action.ConfirmDecision
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelNeed
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.SingleToolCall
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.parseArgs
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One model call: only append the history, estimates only compress once after the trigger point ([ContextCompressor], the entire history remains unchanged), retry the main model's temporary fault with [retry], press harder when the context is too long, then resend again.
 * When lightSteps is enabled, use [router] to divide labor among large and small models (if a lightweight model fails, it will not retry; this step will directly ask the main model). At the start of each task [reset].
 *
 * Both the main model and the lightweight model can be a model group ([ModelPool]): one call is chosen based on member capability and strategy; if it fails, the next one is replaced by [FailoverPolicy];
 * Each member has its own compression status and usage anchors. When switching members, use [viewFor] to remove private data from other models.
 */
internal class ModelCaller(
    private val model: ChatModel,
    private val tools: ToolDispatcher,
    private val router: ModelRouter?,
    private val flags: SpeedFlags,
    private val retry: RetryPolicy,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
    private val autonomous: Boolean = false,
    private val trace: RunTrace? = null,
    /** Main model backup (Project 3): If the main model fails and [Failover] says to switch, take over in order; By default, it doesn't; the behavior is the same as before. */
    private val fallbacks: List<ChatModel> = emptyList(),
) {
    /** Each model's compression state: its own context, the history of each transmission, and the prefix of the request for the lightweight model's compression that does not affect the main model. */
    private val compressors = java.util.IdentityHashMap<ChatModel, ContextCompressor>()
    private fun compressorFor(m: ChatModel) =
        compressors.getOrPut(m) { ContextCompressor(tools.index,
            diffScreens = tools.inlineScreen, triggerOverride = m.capabilities.compactionTriggerTokens,
            foldEvery = m.capabilities.compactionEveryRounds, maxOutput = m.capabilities.maxOutputTokens) }
    private val compactions = java.util.IdentityHashMap<ChatModel, CompactionState>()
    /** In this task, the time already waited for retry (against [RetryPolicy.taskWaitBudgetMs]). */
    private var taskRetryWaitMs = 0L

    /** Main model chain: [model] plus backup. After switching to the current task, use it for the rest of the task (similar to deactivating lightweight models), and return to the main model. */
    private val chain: List<ChatModel> = listOf(model) + fallbacks
    private var chainIndex = 0

    /** In this task, the main model's initial errors and the errors made first by each on-chain model (used when the entire chain fails, as MK-1 Batch 2); [reset] Clear. */
    private var headError: ModelError? = null
    private val trialLog = ArrayList<Pair<Int, ModelError>>()
    /** In this task, chain subscripts ([ModelRetry.skipCooling]) were skipped due to current limit cooldown and not yet asked back; [reset] Empty. */
    private val skippedCooling = ArrayList<Int>()

    /** The most recent main model called the actual model: after switching to backup, it becomes backup; [routed] Record according to it. */
    var lastMainUsed: ChatModel = model
        private set

    /** System prompt for this task: When starting work, spell ([SystemPrompt.assemble]] according to the same tool list assigned to the model), and the task remains unchanged. */
    var systemPrompt: String = ""

    /** Plugin prompt hook: the assembled system prompt sends the model past it; Issue as is when null. */
    var promptTransform: (suspend (String) -> String)? = null

    /** Time spent before the most recent call succeeded (failed requests, backsliding, member changes); Count from the first actual request issued. */
    var lastRetryWaitMs = 0L
        private set

    /** Each reply entered in history is given by the model (by message identity); When switching models, click it to remove private data from other models. If you don't remember it (it's already in history before the mission starts), it's as if the main model gave it. */
    private val producers = java.util.IdentityHashMap<Message, ChatModel>()

    /** Replies with actual usage (by message identity) and the model that gives it serve as anchors for the size of the quantity request ([UsageMeter]); Clears after compressing, rewriting prefixes. */
    private val anchors = java.util.IdentityHashMap<Message, Pair<ChatModel, UsageMeter.Anchor>>()
    /** Fixed overhead estimates for each model's most recent request; When restoring to history, both the usage and usage are recorded at the anchor point. */
    private val lastOverhead = java.util.IdentityHashMap<ChatModel, Int>()

    fun reset(prompt: String) {
        systemPrompt = prompt
        compactions.clear()
        taskRetryWaitMs = 0
        chainIndex = 0
        headError = null
        trialLog.clear()
        skippedCooling.clear()
        lastMainUsed = model
        compressors.values.forEach { it.forget() }
        producers.clear()
        anchors.clear()
        lastOverhead.clear()
    }

    /** Reply to history: note which model gave it; Anchors with real usage are recorded as context sizes. */
    fun noteReply(m: Message, used: ChatModel, usage: Usage?) {
        if (m.role == Role.Assistant) producers[m] = used
        val overhead = lastOverhead[used]
        if (usage != null && overhead != null) anchors[m] = used to UsageMeter.Anchor(usage, overhead)
    }

    /** How large is the total request sent to [using]: The most recent reply it given, with actual usage, anchored as the point; if not, the full amount is estimated (see [UsageMeter]). */
    private fun requestTokens(messages: List<Message>, using: ChatModel, overhead: Int, scale: Double): Int =
        UsageMeter.of(messages, overhead, scale) { m -> anchors[m]?.takeIf { it.first === using }?.second }

    /** Whether the division of labor is working in this task: switch on, lightweight model can connect to mobile steps, and no unrecoverable error deactivation. */
    private val routing: Boolean get() = flags.lightSteps && router?.active == true

    /** Once division of labor is enabled, record the model and role each call in the runtime log (and also record them after disabling for easier comparison). */
    val recordRoles: Boolean get() = flags.lightSteps && router != null

    fun roleOf(m: ChatModel) = if (router?.isLight(m) == true) ROLE_LIGHT else ROLE_MAIN

    /** Which model group is the member used for this call; Single model is null. Subtasks fall back to the main pool when there is no router. */
    fun groupOf(m: ChatModel): String? {
        router?.groupOf(m)?.let { return it }
        val mainPool = model.asPool()
        return if (mainPool === m || mainPool.owns(m)) mainPool.groupName else null
    }

    /**
     * Press [router] to select the model. Lightweight models make errors, no tools are called (responses without calls are final answers, only given by the main model), or you have to abandon, confirm, take over, question further, or do irreversible things,
     * Its reply is not executed (recorded as [ROLE_LIGHT_REJECTED]), so this step asks the main model instead. Before the change, [restarted] is used to report the new start time.
     * Returns the replies and the actual model.
     */
    suspend fun routed(
        history: List<Message>, specs: List<ToolSpec>, track: StepTrack, step: Int, restarted: (Long) -> Unit,
        onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        val r = router?.takeIf { routing } ?: return askRouted(history, specs, step, onText = onText)
        val picked = r.pick(track.context(step, history.any { m -> m.parts.any { it is Part.Image } }).copy(userSpoke = userSpokeSinceReply(history)))
        if (!r.isLight(picked)) return askRouted(history, specs, step, onText = onText)
        // The context of lightweight models may be smaller: it reports an ultra-long form, and how much it folds does not affect the main model (compression status is recorded separately by model).
        val asked = now()
        val light = try {
            complete(history, specs, picked.asPool(), RetryPolicy.NONE, step, onText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Key, amount, model name, and request itself are incorrect, and retrying is useless: the remaining steps of this task use the main model
            if (e is ModelError.Auth || e is ModelError.IllegalHeader || e is ModelError.QuotaExceeded || e is ModelError.ModelNotFound ||
                e is ModelError.ModelNotAvailable || e is ModelError.ToolsUnsupported ||
                e is ModelError.ChatGptLimitReached || e is ModelError.ChatGptNotEligible || e is ModelError.SignInExpired || e is ModelError.AccountPlanNotAllowed ||
                e is ModelError.GroupUnavailable || e is ModelError.GroupExhausted ||
                (e is ModelError.Server && e.status in 400..499)) r.disable()
            null
        }
        val first = light?.first?.parts?.firstActionCall()
        if (light != null && first != null && !needsMain(first)) return light
        r.noteTrouble()
        val reply = light?.first
        val used = light?.second
        val text = reply?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text }?.trim().orEmpty()
        emit(RunEvent.ModelReply(
            now(), step, RunEvent.clip(Redactor.text(text)), first?.name, first?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = true) },
            reply?.usage?.inputTokens, reply?.usage?.outputTokens, reply?.usage?.cachedInputTokens, now() - asked,
            used?.name ?: picked.name, ROLE_LIGHT_REJECTED, group = r.groupOf(picked),
        ))
        emit(RunEvent.State(now(), "light_to_main", first?.name ?: if (light == null) "light_error" else "no_tool"))
        onText?.invoke("")
        restarted(now())
        return askRouted(history, specs, step, onText = onText)
    }

    /** After the last model reply, there is a user's own comment (interject, see [Author.User]); The opening line before the first reply doesn't count. */
    private fun userSpokeSinceReply(history: List<Message>): Boolean {
        val last = history.indexOfLast { it.role == Role.Assistant }
        return last >= 0 && (last + 1 until history.size).any { history[it].author == Author.User }
    }

    private fun needsMain(call: Part.ToolCall): Boolean =
        ModelRouter.mainOnly(call.name, tools.verb(call.name)) ||
            (!autonomous && ConfirmDecision.mayBeIrreversible(tools, call.name, parseArgs(call.argsJson)))

    /**
     * Question [using] (default master model): The output is a compressed copy of the history ([[viewFor]) shown to it.
     * When asking about the main model, follow the main model chain: [complete] abandon (retry exhausted or cannot be retried) and [Failover] says to switch, then switch chains and ask the next one;
     * When the chain is used up, or [Failover] says not to exchange, throws it as is, and the failure statement is the same as when there is no backup. Ask other models to fire one-shot as usual.
     * On-chain models also skip or ask later ones during rate limiting cooldown; rules and frontend [0]]] are shared with the frontend [ModelRetry.skipCooling].
     */
    suspend fun ask(history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null): ModelReply =
        askRouted(history, specs, step, using, onText).first

    /** Same as [ask], returns the model of the actual answer (any member in the group can be one). When asking about the master model, follow the main model chain. */
    suspend fun askRouted(
        history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        if (using !== model) return complete(viewFor(history, using), specs, using.asPool(), retry, step, onText)
        // Statement when the entire chain fails (MK-1 Batch 2): Focusing on the initial errors of the main model, with each backup error (see [terminalError]);
        // Only one model was tried and then returned as-is, just as it was without backup. After each step of the process, first record errors in [trialLog]: after cutting through,
        // The next step starts directly with backup, and the main model's fault isn't at hand; it's only with this record that the whole chain can be pieced together.
        while (true) {
            val current = chain[chainIndex]
            // Same rule as the frontend ([ModelRetry.skipCooling]): It is also cooling current limiting and waiting beyond the model replacement threshold,
            // If you haven't asked about the latter part yet, you don't have to wait so long—ask the ones after that first; If you haven't answered the rest of the questions, I'll ask it again
            val untried = (chainIndex + 1 until chain.size).filter { i -> trialLog.none { it.first == i } }
            if (ModelRetry.skipCooling(current.name, untried.map { chain[it].name })) {
                skippedCooling += chainIndex
                emit(RunEvent.State(now(), "model_switch", "${current.name} -> ${chain[untried.first()].name} cooling"))
                chainIndex = untried.first()
                continue
            }
            try {
                val result = complete(
                    viewFor(history, current), specs, current.asPool(), retry, step, onText,
                    hasFallback = chainIndex + 1 < chain.size,
                )
                lastMainUsed = result.second
                return result
            } catch (e: ModelError) {
                if (trialLog.none { it.first == chainIndex }) trialLog += chainIndex to e
                if (chainIndex == 0 && headError == null) headError = e
                val next = Failover.nextIndex(e, chainIndex, chain.size)
                    // Chain Reaches the End: If you skipped the chain due to cooldown, this error allows you to swap to it before you can swap
                    ?: skippedCooling.firstOrNull { Failover.nextIndex(e, it - 1, it + 1) == it }
                        ?.also { skippedCooling.remove(it) }
                    ?: throw terminalError(e)
                onText?.invoke("")
                emit(RunEvent.State(now(), "model_switch", "${current.name} -> ${chain[next].name} ${RetryPolicy.label(e)}"))
                chainIndex = next
            }
        }
    }

    /** No more on-chain changes, deciding which error to hand over: only tried one model as is; I've tried wrapping the entire chain into [ModelError.ChainFailed]. */
    private fun terminalError(e: ModelError): ModelError {
        return if (trialLog.size < 2) e
        else ModelError.ChainFailed(headError ?: e, trialLog.map { (index, err) -> chain[index].name to err })
    }

    /**
     * History sent to [to]: Not a reply given by [[to], excluding the thought content and private data on the call (these can only be returned as-is to the model that generated it).
     * If you don't remember the source, the reply is treated as provided by the main model: keep it when sending to the main model (or groups with the main model), and strip it when sending it to lightweight models or backup. It only depends on whether the field is present, regardless of service provider.
     */
    private fun viewFor(history: List<Message>, to: ChatModel): List<Message> {
        if (producers.isEmpty() && to === model) return history
        return history.map { m ->
            val from = producers[m]
            val foreign = m.role == Role.Assistant && (from?.let { !belongsTo(to, it) } ?: !belongsTo(to, model))
            if (!foreign || m.parts.none { it is Part.Thinking || (it is Part.ToolCall && it.opaque != null) }) m
            else m.copy(parts = m.parts.mapNotNull { p ->
                when {
                    p is Part.Thinking -> null
                    p is Part.ToolCall && p.opaque != null -> p.copy(opaque = null)
                    else -> p
                }
            })
        }
    }

    /** [from] is a member of [to] this pool; Single models are identical by object. */
    private fun belongsTo(to: ChatModel, from: ChatModel): Boolean =
        (to as? ModelPool)?.owns(from) ?: (to === from)

    /** The moment when the first actual request is made in a call; After switching members, the wait time is counted from that point onward. */
    private class AttemptClock { var firstAttemptAt: Long? = null }

    /**
     * Single call: Arrange members according to strategy and try them one by one; Successfully returned the replies and the actual model.
     * When there are multiple candidates in the group, the same member can retry at most once, leaving the opportunity for the next one; A single model maintains the original number of retries.
     * If you wait a long time to limit your flow, then if there are other members, don't wait and just replace them; The last member checks [hasFallback] (whether there is any redundancy on the main model chain, provided by [[[2]]).
     */
    private suspend fun complete(
        history: List<Message>, specs: List<ToolSpec>, pool: ModelPool, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)? = null, hasFallback: Boolean = false,
    ): Pair<ModelReply, ChatModel> {
        lastRetryWaitMs = 0
        // Single model pool ignores selection criteria: no need to estimate the entire history (this step is expensive in long conversations)
        val candidates = if (pool is SingleMemberPool) pool.members else pool.ordered(needOf(history, specs))
        if (candidates.isEmpty()) throw ModelError.GroupUnavailable(pool.groupName ?: "", "No members available")
        val clock = AttemptClock()
        var last: Throwable? = null
        for ((index, member) in candidates.withIndex()) {
            val using = member.model
            val memberBegan = now()
            try {
                val reply = attemptMember(
                    viewFor(history, using), specs, using, policy, step, onText, clock,
                    maxRetries = if (candidates.size > 1) minOf(policy.maxRetries, 1) else policy.maxRetries,
                    hasNext = index < candidates.lastIndex || hasFallback,
                )
                pool.noteResult(member, now() - memberBegan, null)
                return reply to using
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelError) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (!FailoverPolicy.canFailover(e) || index == candidates.lastIndex) throw e
                onText?.invoke("")
                val next = candidates.getOrNull(index + 1)
                emit(RunEvent.State(
                    now(), "model_route",
                    "${pool.groupName ?: "group"} ${member.label} -> ${next?.label ?: "-"} ${RetryPolicy.label(e)}",
                ))
            } catch (e: Exception) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (index == candidates.lastIndex) throw e
                onText?.invoke("")
            }
        }
        throw last ?: ModelError.GroupUnavailable(pool.groupName ?: "")
    }

    /** A full attempt at [using]: compression, sending request, retrying with the same member, and over-long recompression. [hasNext]: After it gives up, the next member in the group or the on-chain backup swap is available. */
    private suspend fun attemptMember(
        history: List<Message>, specs: List<ToolSpec>, using: ChatModel, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)?, clock: AttemptClock, maxRetries: Int, hasNext: Boolean,
    ): ModelReply {
        val retrier = ModelRetry(policy, maxRetries, hasNext)
        val overhead = TokenEstimate.of(systemPrompt) + specs.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
        val contextTokens = using.capabilities.contextTokens
        val compressor = compressorFor(using)
        var compaction = compactions[using] ?: CompactionState()
        var overflowRetried = false
        var overflowRewrote = false
        while (true) {
            val current = ContextRecovery.ensure(history, compressor.current(history, contextTokens))
            val currentTokens = requestTokens(current, using, overhead, compressor.scale)
            val raw = compressor.compress(history, contextTokens, currentTokens, compaction.aggressive, overhead, using.capabilities.maxImages)
            if (raw.rewritten) anchors.clear()
            val restored = ContextRecovery.ensure(history, raw.messages)
            val sent = if (restored === raw.messages) raw else raw.copy(messages = restored, estimate = TokenEstimate.of(restored))
            val (next, report) = CompactionPolicy.sent(compaction, sent.foldedSteps)
            if (report) emit(RunEvent.Compressed(now(), sent.foldedSteps))
            compaction = next
            compactions[using] = compaction
            try {
                // When the base of the difference is cut or collapsed, the next write operation must send the full amount
                if (tools.inlineScreen) tools.setVisibleObservations(visibleReads(sent.messages))
                // If you hit 429, wait for the global cooldown window to pass before sending (if not cooldown, immediately return, zero overhead).
                ModelRetry.beforeSend(using.name)
                // Counting from the first request submission: Failed requests, retreats, and member changes count as retry waits; preparations before the first submission do not
                val sentAt = now()
                lastRetryWaitMs = clock.firstAttemptAt?.let { sentAt - it } ?: 0L
                if (clock.firstAttemptAt == null) clock.firstAttemptAt = sentAt
                // The main loop executes only the first tool call per turn (the rest parallel_tool_call_skipped): please disable parallel calls on supported protocols with the adapter
                suspend fun invokeModel(): ModelReply = withContext(SingleToolCall()) {
                    val prompt = promptTransform?.invoke(systemPrompt) ?: systemPrompt
                    if (onText == null) using.complete(prompt, sent.messages, specs)
                    else if (using is StreamingChatModel) using.completeStreaming(prompt, sent.messages, specs, onText)
                    else using.complete(prompt, sent.messages, specs).also { result ->
                        result.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                            .takeIf(String::isNotEmpty)?.let(onText)
                    }
                }
                suspend fun send(): ModelReply =
                    if (currentCoroutineContext()[ConversationMeter] != null && roleOf(using) == ROLE_MAIN)
                        withContext(ConversationMeter.MainRequest(step)) { invokeModel() }
                    else invokeModel()
                val reply = if (trace == null) send() else {
                    val change = when {
                        overflowRewrote -> "overflow_compaction folded=" + raw.foldedSteps
                        raw.rewritten && current != sent.messages -> "history_rewritten folded=" + raw.foldedSteps
                        else -> null
                    }
                    overflowRewrote = false
                    trace.modelCall(step, using, tools::verb, change, sent.messages) { send() }
                }
                return reply.also { r ->
                    ModelRetry.succeeded(using.name)
                    lastOverhead[using] = overhead
                    r.usage?.let { compressor.calibrate(sent.estimate + overhead, it.inputTokens) }
                }
            } catch (e: ModelError.ContextTooLong) {
                onText?.invoke("")
                val (after, again) = CompactionPolicy.overflow(compaction, overflowRetried) {
                    compressor.overflow(history, contextTokens, overhead)
                }
                compaction = after
                compactions[using] = compaction
                overflowRetried = true
                if (again) { anchors.clear(); overflowRewrote = true }
                if (!again) throw e
            } catch (e: ModelError) {
                onText?.invoke("")
                // Rate limits are recorded as global cooldowns, others are treated as retreats, rules are shared with the front desk [ModelRetry]
                val wait = retrier.waitAfter(e, using.name, taskRetryWaitMs) ?: throw e
                taskRetryWaitMs += wait
                emit(RunEvent.State(now(), "model_retry", "${roleOf(using)} ${RetryPolicy.label(e)} #${retrier.retries} ${wait}ms"))
                // The waiting cancellation task ends here
                retrier.pause(e, wait)
            }
        }
    }

    /** This request asked members for whether they needed tools, whether they had diagrams, and how much to estimate. */
    private fun needOf(history: List<Message>, specs: List<ToolSpec>): ModelNeed {
        val images = history.sumOf { m -> m.parts.count { it is Part.Image } }
        val overhead = TokenEstimate.of(systemPrompt) + specs.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
        return ModelNeed(
            toolCalls = specs.isNotEmpty(), vision = images > 0, images = images,
            estimatedTokens = TokenEstimate.of(history) + overhead,
        )
    }

    companion object {
        /** [RunEvent.ModelReply.role] value; Null when division of labor is inactive. */
        const val ROLE_MAIN = "main"
        const val ROLE_LIGHT = "light"
        /** The response from the lightweight model was not executed, so this step was changed to asking the main model; Still a single model call, with usage recorded as usual. */
        const val ROLE_LIGHT_REJECTED = "light_rejected"
    }
}

/** Reads in the issued history are still fully visible (by number): read results with element lists and actions with screen objects. */
internal fun visibleReads(messages: List<Message>): Set<String> {
    val out = HashSet<String>()
    for (m in messages) for (p in m.parts) {
        if (p !is Part.ToolResult) continue
        val obj = try { Json.parseToJsonElement(p.content) as? JsonObject } catch (e: SerializationException) { null } ?: continue
        val shown = (obj["screen"] as? JsonObject) ?: obj.takeIf(ScreenElementTable::hasRows) ?: continue
        (shown["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let(out::add)
    }
    return out
}
