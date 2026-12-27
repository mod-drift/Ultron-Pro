package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.OutputLimit

/**
 * Several lines on a model context window. All are counted as **whole requests** (system prompt + tool definition + message, same as the service vendor's input token),
 * Fixed expenses are not deducted here; they are counted from the quantity side ([UsageMeter]), and only counted once. The trigger point is counted only at [of].
 *
 * - [usable]: The window deducts the reserved data for output. Reserved refers to the upper limit of the response in the request ([OutputLimit.of]: the upper limit or default value specified in the model data,
 *   Capped [OutputLimit.CAP], small windows are set to one-quarter of the window), input presses within [usable], plus the reply limit but does not exceed the window.
 * - [margin]: The remainder from the trigger point [usable] (up to [MARGIN_TOKENS], with small windows at a quarter of [usable]); which is also the compression of the backspend,
 *   After pressing, at least this much longer will be used before pressing again, not every step.
 * - [trigger]: The current request exceeds that amount, compressing once per cycle. Not less than the window's [MIN_TRIGGER_SHARE], and not higher than [usable].
 * - [target]: A single compression pushes the entire request below it ([[usable] of [AFTER_COMPACTION], and at least one [margin]) below the trigger point).
 */
class ContextLimits private constructor(
    val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int,
    val minTrigger: Int,
) {
    companion object {
        /** The maximum margin left by the trigger point from the available window. */
        const val MARGIN_TOKENS = 13_000
        /** One compression should be below this proportion of the available window. */
        const val AFTER_COMPACTION = 0.5
        /** Lower limit of trigger points (proportion of the window): Even if you give other trigger points, it won't be so low that you can immediately press it at the start. */
        const val MIN_TRIGGER_SHARE = 0.5

        /**
         * [window]: Model context length. [triggerOverride]: Trigger points given individually by model (tokens for the entire request); Limited between the lower limit and [usable].
         * [maxOutput]: The upper limit of the response specified in the model data ([com.wangzan101.ultronpro.core.model.Capabilities.maxOutputTokens]), not sure if it is null.
         */
        fun of(window: Int, triggerOverride: Int? = null, maxOutput: Int? = null): ContextLimits {
            val w = window.coerceAtLeast(0)
            val usable = if (w == 0) 0 else w - OutputLimit.of(w, maxOutput)
            val margin = minOf(MARGIN_TOKENS, usable / 4)
            val floor = minOf((w * MIN_TRIGGER_SHARE).toInt(), usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(floor, usable)
            val target = minOf((usable * AFTER_COMPACTION).toInt(), trigger - margin).coerceAtLeast(0)
            return ContextLimits(w, usable, trigger, margin, target, floor)
        }
    }
}
