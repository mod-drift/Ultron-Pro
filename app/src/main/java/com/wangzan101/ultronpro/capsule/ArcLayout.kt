package com.wangzan101.ultronpro.capsule

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The center of a button in the sector (pixels, screen coordinates). */
data class ArcSpot(val x: Int, val y: Int)

/**
 * Where to place the sector button after clicking the capsule (pure function): Taking the center of the capsule as the center of the circle, expand an arc toward the screen along the side where the capsule stops.
 * Row from top to bottom; stop left and stop right are mirror images of each other.
 */
object ArcLayout {
    /** Button diameter (dp). */
    const val BUTTON_DP = 46

    /** Arc radius (dp): When there are 6 buttons to zoom in, two adjacent ones will not be squeezed. */
    fun radiusDp(n: Int): Int = if (n >= 6) 165 else 124

    /** The angle of the arc span (degrees). */
    fun spanDeg(n: Int): Int = if (n >= 6) 160 else 150

    /**
     * The center of [n] buttons, from top to bottom. The capsule center is at ([cx], [cy]) and stops at [side]; the i-th button angle
     * θ = -span/2 + i·span/(n-1), center x = cx ∓ cos θ·R (stop on the right to subtract, stop on the left to add), y = cy + sin θ·R.
     * R is usually [radiusDp]; when the entire arc (from the upper edge of the top button to the lower edge of the bottom button) is higher than [bottom] - [top] (horizontal screen, input method pop-up),
     * Keeps the width constant, shrinks R to just down, but does not fold up to the next two buttons; the contraction is not allowed until it is out of bounds.
     * Then move the whole thing up and down: the lower edge of the bottom button should not exceed [bottom], and the upper edge of the top button should not be less than [top] (if it still cannot fit, [top] will prevail).
     * [top]/[bottom] is [DockArea] to get rid of the top and bottom sides of the system bar.
     */
    fun spots(n: Int, side: DockSide, cx: Int, cy: Int, top: Int, bottom: Int, density: Float): List<ArcSpot> {
        if (n <= 0) return emptyList()
        val span = spanDeg(n).toDouble()
        val half = ceil(BUTTON_DP * density / 2).toInt()
        val r = fitRadius(n, span, radiusDp(n) * density.toDouble(), BUTTON_DP * density.toDouble(), bottom - top - 2 * half)
        val dir = if (side == DockSide.Right) -1 else 1
        // First, we take the offsets and then we add them
        val raw = List(n) { i ->
            val theta = Math.toRadians(if (n == 1) 0.0 else -span / 2 + i * span / (n - 1))
            ArcSpot(cx + dir * (cos(theta) * r).roundToInt(), cy + (sin(theta) * r).roundToInt())
        }
        val upper = raw.first().y - half
        val lower = raw.last().y + half
        // First move up until the bottom edge does not come out of the bottom, then move down until the upper edge does not come out of the top, the last step wins
        var shift = minOf(0, bottom - lower)
        if (upper + shift < top) shift = top - upper
        return raw.map { it.copy(y = it.y + shift) }
    }

    /**
     * Actual radius (pixels): The center of the button can occupy [room] height up and down. If it can be placed, use the original radius [nominal]; if it cannot be placed, shrink it to just enough.
     * But not less than the radius of the center of two adjacent buttons that is exactly one button diameter [button] apart. There will be a difference of about 1px when rounded, leaving 1px at each end.
     */
    private fun fitRadius(n: Int, span: Double, nominal: Double, button: Double, room: Int): Double {
        if (n < 2) return nominal
        val reach = sin(Math.toRadians(span / 2))
        if (2 * reach * nominal <= room) return nominal
        val floor = button / (2 * sin(Math.toRadians(span / (n - 1) / 2))) + 1
        return maxOf((room - 1) / (2 * reach), floor).coerceAtMost(nominal)
    }
}
