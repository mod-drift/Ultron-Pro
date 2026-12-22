package com.wangzan101.ultronpro.core.model

data class Capabilities(
    val toolCalls: Boolean,
    val vision: Boolean,
    val contextTokens: Int,
    val reasoning: Boolean,
    /**
     * The accuracy of image positioning (boxing elements on screenshots) has been verified. The points shown in the model frame that have not been verified will be handed over to find_visually only if there is additional supporting evidence.
     */
    val groundingVerified: Boolean = false,
    /** How the server reuses the same prompt word at the beginning (to save money and speed up); it is up to the adapter to decide whether to include a cache tag in the request. */
    val promptCaching: PromptCaching = PromptCaching.Implicit,
    /** The upper limit of one requested image clearly announced by the service provider; no guessing when unknown. */
    val maxImages: Int = Int.MAX_VALUE,
    /** Optional local compression trigger point, based on the number of tokens in the entire request. */
    val compactionTriggerTokens: Int? = null,
    /** Trigger compression based on the number of round trips: If the round trip of a living tool exceeds keepRecent + this value, it will be folded (null = not based on the number of rounds, only based on size). */
    val compactionEveryRounds: Int? = null,
    /**
     * The maximum number of tokens this model can reply at one time (`limit.output` of built-in model data, see [ModelFacts]); null is unknown.
     * Adapter and context reservations are accessed via [OutputLimit], do not read it directly.
     */
    val maxOutputTokens: Int? = null,
)

/**
 * [Implicit]: The server automatically reuses the same beginning, no tags are needed in the request. [Explicit]: Mark the message where to cache (cache_control),
 * If not marked, it will not be reused. [None]: Do not reuse.
 */
enum class PromptCaching(val wire: String) {
    Implicit("implicit"), Explicit("explicit"), None("none");

    companion object {
        fun of(wire: String?): PromptCaching = entries.firstOrNull { it.wire == wire } ?: Implicit
    }
}

enum class ModelRole { Main, Vision, Light }
