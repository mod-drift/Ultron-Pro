package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.OutputLimit

/**
 * Several lines on a model context window. All are calculated based on **whole request** (system prompt word + tool definition + message, the same caliber as the input token reported by the service provider),
 * Fixed overhead is not deducted here, it is calculated from the side of the meter ([UsageMeter]), and is only counted once. The trigger point is only counted at [of].
 *
 * - [usable]: The window deducts the reservation for output. The reservation is the upper limit of the response in the request ([OutputLimit.of]: the upper limit or default value specified in the model data,
 * Cap [OutputLimit.CAP], the small window is a quarter of the window), the input is pressed within [usable], and the upper limit of the reply does not exceed the window.
 * - [margin]: The margin between the trigger point and [usable] (up to [MARGIN_TOKENS], the small window is a quarter of [usable]); it is also the hysteresis after compression,
 * After pressing, it will be at least this long before pressing again, not at every step.
 * - [trigger]: Compress once if the current request exceeds it. Not lower than [MIN_TRIGGER_SHARE] of the window, not higher than [usable].
 * - [target]: One compression should push the entire request below it ([AFTER_COMPACTION] of [usable], and at least one [margin] lower than the trigger point).
 */
class ContextLimits private constructor(
    val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int,
    val minTrigger: Int,
) {
    companion object {
        /** The upper limit of the margin left between the trigger point and the available window. */
        const val MARGIN_TOKENS = 13_000
        /** A compression must be below this ratio of the available window. */
        const val AFTER_COMPACTION = 0.5
        /** The lower limit of the trigger point (proportion of the window): given other trigger points, it will not be so low that it will be suppressed at the beginning. */
        const val MIN_TRIGGER_SHARE = 0.5

        /**
         * [window]: Model context length. [triggerOverride]: The trigger point given separately by the model (the token of the entire request); limited to the lower limit and [usable].
         * [maxOutput]: The upper limit of response specified in the model data ([com.wangzan101.ultronpro.core.model.Capabilities.maxOutputTokens]), if not known, it is null.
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
