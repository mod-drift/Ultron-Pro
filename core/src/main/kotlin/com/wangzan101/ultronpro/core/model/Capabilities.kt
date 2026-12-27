package com.wangzan101.ultronpro.core.model

data class Capabilities(
    val toolCalls: Boolean,
    val vision: Boolean,
    val contextTokens: Int,
    val reasoning: Boolean,
    /**
     * The accuracy of image positioning (highlighting elements in screenshots) has been verified. For points framed by unverified models, find_visually must be supported by other evidence before submitting.
     */
    val groundingVerified: Boolean = false,
    /** How to reuse the same prompt at the beginning of the server (saving money, speeding up); The adapter decides whether the request includes cache tags according to it. */
    val promptCaching: PromptCaching = PromptCaching.Implicit,
    /** The maximum number of images explicitly announced by the service provider in one request; Unaware of the times, one does not suspect suspicion. */
    val maxImages: Int = Int.MAX_VALUE,
    /** Optional local compression trigger points, calculated by the total number of tokens in the entire request. */
    val compactionTriggerTokens: Int? = null,
    /** Compression triggered by round-trip rotation: live tools go back and forth beyond keepRecent + this value, which is folded (null = not by number of rounds, only by size). */
    val compactionEveryRounds: Int? = null,
    /**
     * How many tokens can this model reply? (Built-in model data `limit.output`, see [[ModelFacts]); null means unknown.
     * The adapter and context reservation are accessed by [OutputLimit], and are not read directly.
     */
    val maxOutputTokens: Int? = null,
)

/**
 * [Implicit]: The server automatically reuses with the same prefix; no tags are needed in the request. [Explicit]: Indicate where the cache is cached on the message (cache_control),
 * If not labeled, it will not be reused. [None]: No longer used.
 */
enum class PromptCaching(val wire: String) {
    Implicit("implicit"), Explicit("explicit"), None("none");

    companion object {
        fun of(wire: String?): PromptCaching = entries.firstOrNull { it.wire == wire } ?: Implicit
    }
}

enum class ModelRole { Main, Vision, Light }
