package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.Usage
import kotlin.math.ceil

/**
 * How large is the entire next request (system prompt + tool definition + message, same as [ContextLimits]), and fixed overhead is calculated only once:
 *
 * - Anchor (the most recent reply from the same model with actual usage): the input token for that request (reported by the service provider, including the prompt and tool definition at that time)
 *   + The output sent out in this reply (output minus the thought tokens separately reported by the service provider; thinking does not count as context growth)
 *   + Estimate subsequent messages + Estimate fixed overhead changes since that time (a set of tools and similar setups).
 * - No anchors (Step 1, model changed, just compressed): message + fixed overhead, all estimated.
 *
 * The estimate is always [TokenEstimate] multiplied by the same calibration ratio [scale] (see [ContextCompressor.scale]).
 */
internal object UsageMeter {
    /** The actual usage of a single reply and the estimated fixed overhead at the time of the request (unmultiplied ratio). */
    data class Anchor(val usage: Usage, val overhead: Int)

    fun of(messages: List<Message>, overhead: Int, scale: Double, anchorOf: (Message) -> Anchor? = { null }): Int {
        val at = messages.indexOfLast { it.role == Role.Assistant && anchorOf(it) != null }
        if (at < 0) return estimate(TokenEstimate.of(messages) + overhead, scale)
        val a = anchorOf(messages[at])!!
        val later = TokenEstimate.of(messages.subList(at + 1, messages.size)) + (overhead - a.overhead)
        return a.usage.inputTokens + resent(a.usage) + estimate(later, scale)
    }

    /** The part in the reply that will be input and sent out next time: output minus the separately reported thinking token. */
    fun resent(u: Usage): Int = (u.outputTokens - u.reasoningTokens).coerceAtLeast(0)

    fun estimate(tokens: Int, scale: Double): Int = ceil(tokens * scale).toInt()
}
