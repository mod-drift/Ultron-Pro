package com.wangzan101.ultronpro.cap.phone.display

import com.wangzan101.ultronpro.core.run.ManualControl
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/**
 * Input port for the virtual screen window in dialogue: Users tap/slide/flow touch on the preview screen, converting to virtual screen logical coordinate injection.
 * [fx] / [fy] are the 0:1 coordinates relative to the preview screen (0,0 in the upper left corner, 1,1 in the lower right corner), converted by the current logical height of the virtual screen.
 * Mutually exclusives from task auto-operations via [ManualControl], and only injects after taking over into [ManualControl.State.Manual].
 */
interface PipInput {
    /** The current operating manual control status; Only after entering [ManualControl.State.Manual] is the screen input allowed. */
    val controlState: StateFlow<ManualControl.State>
    /** Record at the start of the gesture, return or resize the old contacts still in line. */
    val controlVersion: Long

    /** Request to take over control of the virtual screen (after emptying the current atomic screen action, enter [ManualControl.State.Manual]). */
    suspend fun beginControl(session: ManualControl.Session): Boolean

    /** Users click "Continue ULTRON-PRO" to return control and continue with the task. */
    fun endControl(): Deferred<Unit>

    /** Cancel the takeover request from the window or return control acquired this time, retaining the pending steps of the task. */
    fun releaseControl(session: ManualControl.Session)

    /** Click (fx, fy) on the preview screen. */
    suspend fun tap(version: Long, fx: Float, fy: Float)

    /** A finger slides along [points] (0:1 coordinates) for about [[durationMs] milliseconds from pressing to lifting; At least two points. */
    suspend fun swipe(version: Long, points: List<Pair<Float, Float>>, durationMs: Long)

    /** Press the back key once on the virtual screen. */
    suspend fun back(version: Long)

    /**
     * Real-time streaming injection of a single or multi-finger touch event ([action] is a combination of [android.view.MotionEvent] action mask and pointer index,
     * [normXs]/[[normYs] are the 0:1 normalized coordinates relative to the image).
     * Returning false means the underlying layer does not support real-time streaming injection (e.g., legacy assistant processes) or currently has no control, and the caller automatically rolls back or ignores it.
     */
    suspend fun injectTouch(
        version: Long,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        normXs: FloatArray,
        normYs: FloatArray,
    ): Boolean

    /** When the gesture is interrupted, only the contacts left by the same press are cleared. */
    suspend fun cancelTouch(version: Long, downTime: Long)

    /** The interface enters or exits real-time touch mode, enabling dynamic switching of the underlying layer to high-frame HD preview (720p@30fps ↔ power-saving background settings). */
    fun onInteractiveChanged(interactive: Boolean)
}
