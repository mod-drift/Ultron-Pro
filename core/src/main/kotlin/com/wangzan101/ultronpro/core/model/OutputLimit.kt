package com.wangzan101.ultronpro.core.model

/**
 * Maximum token for one reply: maximum reply limit for four dialogue adapters, reserved output for context ([com.wangzan101.ultronpro.core.agent.ContextLimits])
 * All take the same number from here, and the main task and bypass call (judging intent, judging ending, summary, etc.) The same batch of adapters is used, meaning the same number is used.
 *
 * - Use it when the model data specifies the upper limit ([Capabilities.maxOutputTokens]); If you don't know, use [DEFAULT].
 * - None exceed [CAP], and no more than a quarter of the context window: the larger the reply limit, the smaller the input window (most servers require input + reply limit not to exceed the window),
 *   [CAP] is already enough to write an entire file at once, save a small app, and think while running it, thinking also accounts for this portion.
 *
 * For protocols that must be given numbers (Anthropic `max_tokens` is required), use [of]]; Optionally (Chat Completions, generateContent, Responses)
 * Only send [known] when the data specifies the upper limit; if not, use the server's default to avoid rejecting the upper limit of a particular model.
 */
object OutputLimit {
    /** Response limit when the model is unknown: mainstream models have no lower limit than this (previously, 4096 truncated calls to large parameter tools like writing files). */
    const val DEFAULT = 32_000

    /** Maximum recovery limit: No matter how large the data is written, it should not exceed it, so as not to leave too many windows for output. */
    const val CAP = 64_000

    /** The data specifies the maximum replies at the time of the cap (limited to [CAP] and within a quarter of the window); Not sure if it is null. */
    fun known(caps: Capabilities): Int? = known(caps.contextTokens, caps.maxOutputTokens)

    /** You must set a maximum response limit for a number: [known]; if you don't know how to use [DEFAULT] (also limited to within a quarter of the window). */
    fun of(caps: Capabilities): Int = of(caps.contextTokens, caps.maxOutputTokens)

    fun known(window: Int, maxOutput: Int?): Int? = maxOutput?.takeIf { it > 0 }?.let { clamp(it, window) }

    fun of(window: Int, maxOutput: Int?): Int = known(window, maxOutput) ?: clamp(DEFAULT, window)

    private fun clamp(tokens: Int, window: Int): Int {
        val capped = minOf(tokens, CAP)
        return if (window > 0) minOf(capped, window / 4) else capped
    }
}
