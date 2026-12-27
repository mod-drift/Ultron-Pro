package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Turn the scroll wheel to the result of a value. [reached] arrived; [value] The value displayed at this moment (not read as null), [from] displayed at the start; [attempts] Performed several actions
 * (Input, roll, drag count once each); [method] Final approach: text (direct input), actions (seamless scrolling), drag (drag);
 * [error] Reasons for not reaching the time (ref_expired, not_a_wheel, unknown_value, at_end, not_moving, not_reached......), [hint] Additional notes on the port.
 */
data class WheelOutcome(
    val reached: Boolean,
    val value: String?,
    val from: String?,
    val attempts: Int,
    val method: String,
    val error: String? = null,
    val hint: String? = null,
)
