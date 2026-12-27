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
 * A sequence of models arranged in order (main ones first, backups after; Only one is fine), for the front desk (chat and calls): they do not go through [ModelCaller],
 * Nor does it have model groups and health records like [GroupPool]. Handle failures like the main task loop: temporary faults (rate limiting, 5xx, network, stream disconnection, bad frames in the stream)
 * First, retry on the same model by pressing [retry] (how long to wait, current limiting and cooling all go to [ModelRetry], and the same set as [[ModelCaller]),
 * After abandonment, if the error is transferable, replace it with the next one ([FailoverPolicy.canFailover], if no one in the group is available, you can still switch). Each call starts from the main model,
 * The main model is still undergoing current limiting and cooling, and the waiting time has exceeded the threshold for model replacement. If there are models that don't require such a long wait, first ask the later ones ([ModelRetry.skipCooling]);
 * I didn't answer the rest of the answers, so I went back and waited for the skipped model to cool down.
 * [RetryPolicy.taskWaitBudgetMs] refers to the total time spent on waiting for retries in a single call.
 *
 * When switching models, remove the thinking content and tool calls from other models and call private fields ([stripForeignPrivate]); The stream has already been spat out; before retrying or changing models, clear it with onText("").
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
        // Retry [ModelRetry] on the index model; Throw it out when giving up, and throw it out at the end
        suspend fun ask(index: Int): ModelReply {
            val model = models[index]
            // The main model is as described above; When switching to backup, it can't read other parties' private fields, so sending them as is often gets directly rejected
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
            // This model is still throttling and cooling, and the wait has exceeded the threshold for model replacement. There are others who don't have to wait so long: ask the ones behind first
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
        // The rest of the questions were not answered: I would ask again after the models I skipped cooled down, just like when I hadn't skipped, every model would be asked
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
