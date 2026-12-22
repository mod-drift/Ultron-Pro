package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The caller only executes the first tool call in each round (task main loop, the rest return to `parallel_tool_call_skipped`): put it into the coroutine context,
 * The adapter requests to turn off parallel tool calls on supported protocols to prevent the model from writing several calls that will not be executed.
 * Chat Completions and Responses send `parallel_tool_calls: false`, Anthropic send `tool_choice.disable_parallel_tool_use`;
 * Gemini does not have this switch. Only send on requests with tools.
 * Callers such as the front desk and personal assistant that execute all calls in one round are still allowed to be parallelized.
 */
internal class SingleToolCall : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SingleToolCall> {
        suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
    }
}
