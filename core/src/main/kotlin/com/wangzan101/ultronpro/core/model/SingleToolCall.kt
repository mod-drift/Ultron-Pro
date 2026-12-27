package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The caller only executes the first utility call per round (task main loop, all other returns `parallel_tool_call_skipped`): placed into the coroutine context,
 * The adapter requests to disable parallel tool calls on supported protocols, preventing the model from writing several calls that won't be executed in vain.
 * Chat Complications and Responses sent `parallel_tool_calls: false`, Anthropic sent `tool_choice.disable_parallel_tool_use`];
 * Gemini does not have this switch. Only send on requests with tools.
 * Front desk and personal assistants that execute all calls in a round are not allowed to be left behind; parallel operations are still allowed as usual.
 */
internal class SingleToolCall : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SingleToolCall> {
        suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
    }
}
