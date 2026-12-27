package com.wangzan101.ultronpro.core.screen.uistate

/**
 * All departmental thresholds used to judge action effects are concentrated in one place. These are all predetermined initial values, which must be calibrated according to the actual machine's recorded operation (the interface and results before and after the action).
 * When making changes, look at the examples of ActionEffectTest and FrameDiffTest together. Coordinates are normalized to 0–999.
 */
object EffectTuning {
    // ---- Interface Structure ----
    /** Noticeably changed: at least in so many ways...... */
    const val MAJOR_MIN = 3
    /** …… And at least this proportion of the elements. */
    const val MAJOR_SHARE = 0.10
    /** The same input box was replaced: the front and back centers should not be more far apart. */
    const val NEAR = 50
    /** When reading back, it recognizes an input box: the centers are no more than this far apart. */
    const val SAME_FIELD = 120
    /** When there are fewer elements with information (self-drawn interface), large-scale changes in the image are noticeably different. */
    const val FEW_ELEMENTS = 3

    // ---- Images (corroborating; Grids and thresholds can be found in FrameTuning) ----
    /** Coordinate actions show how large a block (half width) is around the landing point. */
    const val POINT_REGION = 60

    // ---- Waiting ----
    /** Ports do not have an upper limit for interface stability before judging effects when waiting for the interface in an action. */
    const val SETTLE_MS = 1_500L
    /** When it looks unchanged, I wait so long to review it again (the interface might update asynchronously). */
    const val RECHECK_MS = 700L
    /** Taking a quick look before the action takes the most time; If you can't make time, just judge based on the fact of the port. */
    const val PROBE_MS = 1_000L
    /** After the action, the effect is judged to take up to more time (waiting for the read interface); When you arrive, draw conclusions based on the facts you already have. */
    const val BUDGET_MS = 2_500L
}
