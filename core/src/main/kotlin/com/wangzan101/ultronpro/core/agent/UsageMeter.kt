package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.Usage
import kotlin.math.ceil

/**
 * How big will the next request be (system prompt word + tool definition + message, the same caliber as [ContextLimits]), the fixed overhead is only counted once:
 *
 * - With anchor point (the latest reply with real usage of the same model): the input token of that request (reported by the service provider, including the prompt word and tool definition at that time)
 * + The output that will be sent out again in this reply (the output minus the thinking token reported separately by the service provider, thinking does not count as context growth)
 * + An estimate of subsequent messages + An estimate of how fixed overhead has changed since that time (expanding a set of tools, etc.).
 * - No anchor point (first step, changed model, just compressed): message + fixed overhead, all estimated.
 *
 * The estimate is always [TokenEstimate] multiplied by the same calibration ratio [scale] (see [ContextCompressor.scale]).
 */
internal object UsageMeter {
    /** The actual cost of a reply, and the estimated fixed cost of making that request (not multiplied by the ratio). */
    data class Anchor(val usage: Usage, val overhead: Int)

    fun of(messages: List<Message>, overhead: Int, scale: Double, anchorOf: (Message) -> Anchor? = { null }): Int {
        val at = messages.indexOfLast { it.role == Role.Assistant && anchorOf(it) != null }
        if (at < 0) return estimate(TokenEstimate.of(messages) + overhead, scale)
        val a = anchorOf(messages[at])!!
        val later = TokenEstimate.of(messages.subList(at + 1, messages.size)) + (overhead - a.overhead)
        return a.usage.inputTokens + resent(a.usage) + estimate(later, scale)
    }

    /** The part of the reply that will be sent out as input next time: the output minus the thought token reported separately. */
    fun resent(u: Usage): Int = (u.outputTokens - u.reasoningTokens).coerceAtLeast(0)

    fun estimate(tokens: Int, scale: Double): Int = ceil(tokens * scale).toInt()
}
