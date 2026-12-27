package com.wangzan101.ultronpro.chat.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * The gesture physics of picture-in-picture small windows, measured in pixels and seconds, is unrelated to the interface for testing.
 * When releasing, project the landing point by speed (like inertia roll to stop), then find the nearest angle;
 * Critical damping spring for homing (damping ratio 1, response 0.4 seconds): does not rebound, can continue moving from current speed, can be interrupted at any time.
 */
object PipPhysics {
    enum class Corner { TopStart, TopEnd, BottomStart, BottomEnd }

    /**
     * The area where the window can stop: [width]×[[height] is the entire frame, [pipWidth]×[pipHeight] is the current size of the window;
     * [top]/[[bottom] is the height of the top bar and input box to be cleared, and [margin] is the distance from the edge.
     */
    data class Bounds(
        val width: Float,
        val height: Float,
        val pipWidth: Float,
        val pipHeight: Float,
        val margin: Float,
        val top: Float,
        val bottom: Float,
    ) {
        /** When space is insufficient (windows too narrow or too low, such as a keyboard popping up), it's better to stick to the upper left rather than crawl under the top bar. */
        fun position(c: Corner): Pair<Float, Float> {
            val left = margin
            val right = maxOf(left, width - pipWidth - margin)
            val upper = top + margin
            val lower = maxOf(upper, height - pipHeight - bottom - margin)
            return when (c) {
                Corner.TopStart -> left to upper
                Corner.TopEnd -> right to upper
                Corner.BottomStart -> left to lower
                Corner.BottomEnd -> right to lower
            }
        }
    }

    private const val DECELERATION = 0.998f

    /**
     * How far should the small window be from the bottom of the screen? [collapsedShare] is 1 for the closed window: allow the top bar and input bar ([collapsedTop]/[[collapsedBottom]);
     * Set to 0 is the expanded large window: only open the system bar ([safeTop]/[[safeBottom]) — at this point, the entire background is already darkened, and the top bar and input bar are inaccessible from the start,
     * The small window can be placed across the entire screen, no longer limited to a small central area. Interpolate proportionally between them, and when unfolding or storing, move slowly along with them.
     */
    fun restingInsets(
        collapsedTop: Float, collapsedBottom: Float,
        safeTop: Float, safeBottom: Float, collapsedShare: Float,
    ): Pair<Float, Float> {
        val s = collapsedShare.coerceIn(0f, 1f)
        fun at(safe: Float, collapsed: Float) = safe + (collapsed - safe) * s
        return at(safeTop, collapsedTop) to at(safeBottom, collapsedBottom)
    }

    /** After throwing it out at [velocity] (pixels per second), it decays to 0.998 times the speed per millisecond, and how far can you slide in the end? */
    fun project(velocity: Float): Float = (velocity / 1000f) * DECELERATION / (1f - DECELERATION)

    /** The angle to be attached after releasing the hand at speed ([[x],[[y]) at speed ([vx],[vy]). */
    fun snapCorner(x: Float, y: Float, vx: Float, vy: Float, bounds: Bounds): Corner {
        val px = x + project(vx)
        val py = y + project(vy)
        return Corner.entries.minBy { c ->
            val (cx, cy) = bounds.position(c)
            hypot(cx - px, cy - py)
        }
    }

    /** The state of a one-dimensional spring: position and velocity. */
    data class Motion(val position: Float, val velocity: Float)

    class Spring(response: Float = 0.4f, dampingRatio: Float = 1f) {
        private val stiffness = (2 * PI / response).pow(2).toFloat()
        private val damping = (4 * PI * dampingRatio / response).toFloat()

        /** Advance [dt] seconds (semi-implicit Euler; The maximum duration per frame is 32 milliseconds, so frame drops won't cause divergence). */
        fun step(m: Motion, target: Float, dt: Float): Motion {
            val t = dt.coerceIn(0f, MAX_DT)
            val v = m.velocity + (-stiffness * (m.position - target) - damping * m.velocity) * t
            return Motion(m.position + v * t, v)
        }

        fun settled(m: Motion, target: Float) = abs(m.position - target) < REST_DISTANCE && abs(m.velocity) < REST_VELOCITY
    }

    private const val MAX_DT = 0.032f
    private const val REST_DISTANCE = 0.5f
    private const val REST_VELOCITY = 5f
}
