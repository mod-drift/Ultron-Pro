package com.wangzan101.ultronpro.core.cap.web.cdp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import com.wangzan101.ultronpro.core.screen.uistate.Pace
import kotlin.random.Random

/**
 * Rhythm of DevTools mouse and keyboard: move the mouse along a short arc and then press, hold for a while and then lift, there are uneven intervals between keys, and the scroll wheel rotates one grid at a time.
 * All durations and amplitudes have upper and lower limits ([Limits]), so the total duration of a single action is bounded. [Instant] No pauses or intermediate points are added
 * (The event sequence is the same as when it is not tempo; it is used by testing and callers who do not require a rhythm.)
 */
class InputPacing(private val random: Random?, val limits: Limits = Limits()) {
    /**
     * Upper and lower limits. Duration: milliseconds, distance per CSS pixel.
     * [approachPx]: When the pointer is unknown, how far from the target it moves; [bowFraction] / [[maxBowPx]: Maximum distance of trajectory deviation from the line (relative distance / absolute);
     * [maxKeyedChars]: Text exceeding this length is passed to the input box (like pasting), no more typing one by one.
     */
    data class Limits(
        val moveSteps: IntRange = 4..9,
        val moveStepMs: LongRange = 8L..22L,
        val approachPx: IntRange = 60..180,
        val bowFraction: Double = 0.12,
        val maxBowPx: Double = 40.0,
        val dwellMs: LongRange = 40L..120L,
        val pressMs: LongRange = 50L..120L,
        val keyHoldMs: LongRange = 25L..70L,
        val keyGapMs: LongRange = 35L..120L,
        val modifierGapMs: LongRange = 15L..45L,
        val wheelNotchPx: Double = 53.0,
        val maxNotches: Int = 12,
        val wheelGapMs: LongRange = 25L..70L,
        val maxKeyedChars: Int = 30,
    )

    /** Rhythmic (not [Instant]). */
    val paced: Boolean get() = random != null

    fun dwell(): Long = pick(limits.dwellMs)
    fun press(): Long = pick(limits.pressMs)
    fun keyHold(): Long = pick(limits.keyHoldMs)
    fun keyGap(): Long = pick(limits.keyGapMs)
    fun modifierGap(): Long = pick(limits.modifierGapMs)
    fun moveStep(): Long = pick(limits.moveStepMs)
    fun wheelGap(): Long = pick(limits.wheelGapMs)

    private fun pick(r: LongRange): Long = random?.let { Pace.pick(it, r) } ?: 0L

    /** Starting point when the pointer is unknown: somewhere [Limits.approachPx] away from the target (coordinates not less than 0). [Instant] is the goal itself. */
    fun origin(x: Double, y: Double): Pair<Double, Double> {
        val r = random ?: return x to y
        val dist = Pace.pick(r, limits.approachPx).toDouble()
        val angle = r.nextDouble(0.0, 2 * PI)
        return (x + dist * cos(angle)).coerceAtLeast(0.0) to (y + dist * sin(angle)).coerceAtLeast(0.0)
    }

    /**
     * From [from] to [to] midpoint (excluding the starting point, the last is exactly the end): a quadratic Bézier arc, with both ends slow and the middle fast.
     * [Instant] or only the endpoint when the distance is less than 3 pixels.
     */
    fun path(from: Pair<Double, Double>, to: Pair<Double, Double>): List<Pair<Double, Double>> {
        val r = random ?: return listOf(to)
        val (x0, y0) = from
        val (x1, y1) = to
        val dist = hypot(x1 - x0, y1 - y0)
        if (dist < 3.0) return listOf(to)
        val n = Pace.pick(r, limits.moveSteps)
        val c = Pace.control(from, to, Pace.bow(r, dist, limits.bowFraction, limits.maxBowPx))
        return (1..n).map { i -> if (i == n) to else Pace.bezier(from, c, to, Pace.ease(i.toDouble() / n)) }
    }

    /**
     * Divide the scroll distance [distance] (positive downward) into individual scroll wheel increments, which together exactly [distance]: each square [Limits.wheelNotchPx],
     * The last square is the remaining fraction; When the number of slots exceeds [Limits.maxNotches], it is changed to [Limits.maxNotches] equal slot (each slot is slightly larger, so the total duration is limited).
     * [Instant] is used to roll all at once. 0 is an empty table.
     */
    fun notches(distance: Double): List<Double> {
        if (distance == 0.0) return emptyList()
        if (random == null) return listOf(distance)
        val sign = if (distance < 0) -1.0 else 1.0
        val total = abs(distance)
        val count = ceil(total / limits.wheelNotchPx - 1e-9).toInt().coerceAtLeast(1)
        if (count > limits.maxNotches) return List(limits.maxNotches) { sign * total / limits.maxNotches }
        return List(count) { i -> sign * if (i < count - 1) limits.wheelNotchPx else total - limits.wheelNotchPx * (count - 1) }
    }

    companion object {
        /** No pauses, no middle points. */
        val Instant = InputPacing(null)

        /** Like the rhythm of human hands; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits()) = InputPacing(random, limits)
    }
}
