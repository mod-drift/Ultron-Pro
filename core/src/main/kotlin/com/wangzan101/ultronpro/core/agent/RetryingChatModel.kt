package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

/**
 * A series of models arranged in order (the main one is in front, followed by backup; only one is OK), for the front desk (chat and call): they do not go through [ModelCaller],
 * Nor does it have model groups and health records like [GroupPool] does. Failures are handled in the same way as the task main loop: temporary failures (current limiting, 5xx, network, flow interruption, bad frames in the flow)
 * First press [retry] on the same model to try again (wait for as long as you want, and use [ModelRetry] for current limit cooling, which is the same as [ModelCaller]),
 * After giving up, the error can be transferred to the next one ([FailoverPolicy.canFailover], even if no one in the group is available). Each call starts from the main model,
 * The main model is still cooling under current limit and has to wait beyond the threshold for model change. If there is a model later that does not need to wait so long, ask the latter first ([ModelRetry.skipCooling]);
 * I haven’t answered the rest of the questions yet, so I’ll go back and wait until the skipped model has cooled down and ask it.
 * [RetryPolicy.taskWaitBudgetMs] manages the total time spent waiting for retries in a call.
 *
 * When changing models, remove the thinking content and tool call private fields of other models ([stripForeignPrivate]); words have been spoken in the stream, use onText("") to clear them before retrying or changing models.
 */
class RetryingChatModel(
    private val models: List<ChatModel>,
    private val retry: RetryPolicy = RetryPolicy(),
) : StreamingChatModel {
    init {
        require(models.isNotEmpty()) { "RetryingChatModel requires at least one model" }
    }

    override val capabilities: Capabilities
        get() = models.first().capabilities

    override val name: String
        get() = models.first().name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        var waited = 0L
        // Press [ModelRetry] to retry on a index model; discard its last error
        suspend fun ask(index: Int): ModelReply {
            val model = models[index]
            // The main model looks at the above; when it is available, it can't read the private fields of another home, and the original text is often directly rejected
            val view = if (index == 0) messages else stripForeignPrivate(messages)
            val again = ModelRetry(retry, hasNext = index < models.lastIndex)
            while (true) {
                try {
                    ModelRetry.beforeSend(model.name)
                    return send(model, system, view, tools, onText).also { ModelRetry.succeeded(model.name) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onText?.invoke("")
                    val wait = (e as? ModelError)?.let { again.waitAfter(it, model.name, waited) } ?: throw e
                    waited += wait
                    again.pause(e as ModelError, wait)
                }
            }
        }
        var last: Throwable? = null
        val skipped = ArrayList<Int>()
        for (index in models.indices) {
            // This model is still cold, waiting beyond the threshold of changing the model, and there's not much to wait for: ask the back
            if (ModelRetry.skipCooling(models[index].name, models.drop(index + 1).map { it.name })) {
                skipped += index
                continue
            }
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (index == models.lastIndex || !canFailover(e)) break
            }
        }
        // And then the rest of the story didn't come out: when the jumper cooled, every one of the jumpers asked
        for (index in skipped) {
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (!canFailover(e)) break
            }
        }
        throw last ?: IllegalStateException("RetryingChatModel has no models")
    }

    private suspend fun send(model: ChatModel, system: String, view: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply =
        if (onText != null && model is StreamingChatModel) {
            model.completeStreaming(system, view, tools, onText)
        } else {
            model.complete(system, view, tools).also { r ->
                if (onText != null) {
                    r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                        .takeIf { it.isNotEmpty() }?.let(onText)
                }
            }
        }

    private fun canFailover(e: Throwable): Boolean =
        FailoverPolicy.canFailover(e) ||
            e is ModelError.GroupExhausted ||
            e is ModelError.GroupUnavailable
}
