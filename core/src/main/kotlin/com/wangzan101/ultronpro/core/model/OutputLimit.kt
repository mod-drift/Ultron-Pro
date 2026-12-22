package com.wangzan101.ultronpro.core.model

/**
 * The maximum number of tokens given for one reply: the upper limit of replies for four dialogue adapters, and the reservation of context for output ([com.wangzan101.ultronpro.core.agent.ContextLimits])
 * The same number is taken from here. The main task and bypass calls (determination of intention, determination of ending, summary...) use the same batch of adapters, which is the same number.
 *
 * - If the model information states the upper limit ([Capabilities.maxOutputTokens]), use it; if you don’t know, use [DEFAULT].
 * - Neither exceeds [CAP], nor exceeds a quarter of the context window: the larger the reply upper limit, the smaller the window for input (most servers require input + the reply upper limit does not exceed the window),
 * [CAP] is enough to write the entire file and save a small application at once, and thinking also takes up this share when thinking is turned on.
 *
 * The protocol must be given (`max_tokens` will be filled in by [of]; it can be given without (Chat Completions, generateContent, Responses)
 * Only use [known] when the upper limit is specified in the data. If it is not specified, the server defaults to avoid being rejected if it exceeds the upper limit of a certain model.
 */
object OutputLimit {
    /** The upper limit of the reply when the upper limit of the model is not known: the upper limit of mainstream models is not lower than it (previously 4096 would truncate large parameter tool calls such as writing files). */
    const val DEFAULT = 32_000

    /** The upper limit of the reply: no matter how large the upper limit of data writing is, it should not exceed it, so as not to reserve too many windows for output. */
    const val CAP = 64_000

    /** The data states the upper limit of the response time (limited to [CAP] and within a quarter of the window); if not known, it is null. */
    fun known(caps: Capabilities): Int? = known(caps.contextTokens, caps.maxOutputTokens)

    /** Be sure to give a number of hours of reply upper limit: [known], if you don’t know, use [DEFAULT] (also limited to within a quarter of the window). */
    fun of(caps: Capabilities): Int = of(caps.contextTokens, caps.maxOutputTokens)

    fun known(window: Int, maxOutput: Int?): Int? = maxOutput?.takeIf { it > 0 }?.let { clamp(it, window) }

    fun of(window: Int, maxOutput: Int?): Int = known(window, maxOutput) ?: clamp(DEFAULT, window)

    private fun clamp(tokens: Int, window: Int): Int {
        val capped = minOf(tokens, CAP)
        return if (window > 0) minOf(capped, window / 4) else capped
    }
}
