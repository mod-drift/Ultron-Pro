package com.wangzan101.ultronpro.cap.phone.display

import com.wangzan101.ultronpro.core.run.ManualControl
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/**
 * The input port of the virtual screen window in the dialogue: the user clicks/swipes/flush-touches on the preview screen, and the converted virtual screen logical coordinates are injected.
 * [fx] / [fy] are 0..1 coordinates relative to the preview screen (upper left corner 0,0, lower right corner 1,1), which are converted according to the current logical width and height of the virtual screen.
 * Mutually exclusive with task automatic operation through [ManualControl], only injected after the takeover enters [ManualControl.State.Manual].
 */
interface PipInput {
    /** The currently running manual control state; screen input is released only after entering [ManualControl.State.Manual]. */
    val controlState: StateFlow<ManualControl.State>
    /** Records when the gesture starts and rejects old contacts that are still queued after being handed back or resized. */
    val controlVersion: Long

    /** Apply to take over control of the virtual screen (enter [ManualControl.State.Manual] after clearing the current atomic screen action). */
    suspend fun beginControl(session: ManualControl.Session): Boolean

    /** The user clicks "Continue ULTRON-PRO" to return control and continue the mission. */
    fun endControl(): Deferred<Unit>

    /** Cancel the takeover application of the small window or return the control obtained this time, and retain the pending confirmation steps of the task. */
    fun releaseControl(session: ManualControl.Session)

    /** Click (fx, fy) on the preview screen. */
    suspend fun tap(version: Long, fx: Float, fy: Float)

    /** Slide a finger along [points] (0..1 coordinates), and it takes about [durationMs] milliseconds from pressing to lifting; at least two points. */
    suspend fun swipe(version: Long, points: List<Pair<Float, Float>>, durationMs: Long)

    /** Press the return key once on the virtual screen. */
    suspend fun back(version: Long)

    /**
     * Real-time streaming injection of a single or multi-finger touch event ([action] is a combination of [android.view.MotionEvent] action mask and pointer index,
     * [normXs]/[normYs] is the 0..1 normalized coordinates relative to the screen).
     * Returning false indicates that the underlying layer does not support real-time streaming injection (such as the old version of the helper process) or currently has no control, and the caller automatically rolls back or ignores it.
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

    /** The interface enters or exits the real-time touch state, allowing the underlying layer to dynamically switch to high frame rate HD preview (720p@30fps ↔ background power-saving mode). */
    fun onInteractiveChanged(interactive: Boolean)
}
