package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.DOUBLE_TAP_GAP_MS
import com.wangzan101.ultronpro.core.screen.uistate.Pace
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Rhythm of phone gestures: pause before your finger lands, tap and hold for varying lengths, place near the center of the element slightly offset (always inside the element),
 * Slide along a short arc, accelerate first, then decelerate, and the duration fluctuates around a set value. All durations and amplitudes have upper and lower limits ([Limits]), so the total duration of a single action is bounded.
 * [Instant] No pauses, deviations, or radians are added; the duration remains the same as before (tap [TAP_MS], double-click the interval [DOUBLE_TAP_GAP_MS], slide to move straight lines at a constant speed for the set duration).
 */
class GesturePacing(private val random: Random?, val limits: Limits = Limits()) {
    /**
     * Upper and lower limits. Duration: milliseconds, distance per pixel.
     * [approachMs]: a pause before the finger falls; [pressMs]: Click and hold; [doublePressMs] / [doubleGapMs]: Double-click to hold each and between two taps
     * (The system recognizes double taps with intervals of 40–300 milliseconds); [jitterFraction] / [[maxJitterPx] / [minJitterSpanPx]: The point of the element is off-center
     * The ratio not exceeding the element's width (height) and the number of pixels is not biased from the direction narrower (shorter) than [minJitterSpanPx]; [pointJitterPx]: Deviation when using coordinate points;
     * [durationJitter]: The proportion of the sliding duration fluctuates up and down; [holdStretch]: hold in place (the start and end points almost coincide, such as long pressing) only lengthen, not shorten, up to this ratio;
     * [stillPx]: If the start and end points are less than this far, it counts as holding the position in place; [bowFraction] / [maxBowPx]: The maximum deviation of the arc from the straight line;
     * [sampleMs]: The time interval between two adjacent points when the finger moves; [maxPoints]: At most this many points in one stroke;
     * [dragMs]: Sliding for a duration longer than this is considered slow drag; at the end, when slowing down to stopping or releasing, do not shake; Shorter speeds when letting go are [flingEndSpeed] times the average speed
     * (The release speed is similar to the previous steady sliding motion, with the rolling distance unchanged.)
     */
    data class Limits(
        val approachMs: LongRange = 30L..120L,
        val pressMs: LongRange = 50L..120L,
        val doublePressMs: LongRange = 40L..90L,
        val doubleGapMs: LongRange = 80L..140L,
        val jitterFraction: Double = 0.2,
        val maxJitterPx: Int = 12,
        val minJitterSpanPx: Int = 24,
        val pointJitterPx: Int = 3,
        val durationJitter: Double = 0.08,
        val holdStretch: Double = 0.12,
        val stillPx: Double = 3.0,
        val bowFraction: Double = 0.06,
        val maxBowPx: Double = 30.0,
        val sampleMs: LongRange = 8L..16L,
        val maxPoints: Int = 600,
        val dragMs: Long = 800L,
        val flingEndSpeed: ClosedFloatingPointRange<Double> = 0.9..1.0,
    )

    /** A point in a stroke: relative to the falling moment [t] milliseconds, the finger is at ([[x],[[y]). */
    data class Point(val x: Double, val y: Double, val t: Long)

    /** One stroke: the point from pressing to lifting (the first t is 0, the last is the moment and position of lifting). */
    data class Stroke(val points: List<Point>) {
        val durationMs: Long get() = points.last().t
    }

    /** Rhythmic (not [Instant]). */
    val paced: Boolean get() = random != null

    fun approach(): Long = pick(limits.approachMs, 0L)
    fun press(): Long = pick(limits.pressMs, TAP_MS)
    fun doublePress(): Long = pick(limits.doublePressMs, TAP_MS)
    fun doubleGap(): Long = pick(limits.doubleGapMs, DOUBLE_TAP_GAP_MS)

    private fun pick(r: LongRange, instant: Long): Long = random?.let { Pace.pick(it, r) } ?: instant

    /**
     * The placement point of the point element ([left],[top])–([right],[bottom]) (excluding right and bottom): near the center (rounded like Rect.centerX/centerY),
     * Deviations from the width (height) of [Limits.jitterFraction] and [Limits.maxJitterPx], with more toward the center; The narrow direction is not off. The focus is always in the elements.
     */
    fun within(left: Int, top: Int, right: Int, bottom: Int): Pair<Int, Int> {
        val cx = (left + right) shr 1
        val cy = (top + bottom) shr 1
        val r = random ?: return cx to cy
        fun reach(span: Int) = if (span < limits.minJitterSpanPx) 0 else minOf((span * limits.jitterFraction).toInt(), limits.maxJitterPx)
        return (cx + offset(r, reach(right - left))).coerceIn(left, maxOf(left, right - 1)) to
            (cy + offset(r, reach(bottom - top))).coerceIn(top, maxOf(top, bottom - 1))
    }

    /** Landing point when using coordinate points: within [Limits.pointJitterPx] near the given point (less than 1dp, the point will not deviate to other controls); Coordinates not less than 0. */
    fun near(x: Int, y: Int): Pair<Int, Int> {
        val r = random ?: return x to y
        return (x + offset(r, limits.pointJitterPx)).coerceAtLeast(0) to (y + offset(r, limits.pointJitterPx)).coerceAtLeast(0)
    }

    // Sum of two uniform numbers (triangular distribution): most near the center, not exceeding ± reach
    private fun offset(r: Random, reach: Int): Int =
        if (reach <= 0) 0 else ((r.nextDouble() + r.nextDouble() - 1.0) * reach).roundToInt().coerceIn(-reach, reach)

    /** Duration of gestures with several fingers moving simultaneously (without [stroke] points): The given value fluctuates up and down [Limits.durationJitter]. */
    fun duration(durationMs: Long): Long {
        val r = random ?: return durationMs
        return (durationMs * (1 + r.nextDouble(-limits.durationJitter, limits.durationJitter))).roundToLong().coerceAtLeast(1)
    }

    /**
     * A finger follows a stroke to the left or right of [path] (at least two dots). The start and end points remain unchanged; When [bow] is true, a short arc is drawn between two points
     * (Only for the paths of two points; multi-point paths are drawn by the caller and follow accordingly.) [bounds] When (width, height) is given, all points are sandwiched inside the screen.
     * When the start and end points almost coincide, press and hold in place: only the start and end points, with the duration only increasing and not shortening (holding still lasts long enough).
     * [Instant]: The point is [path], and time is allocated at a constant speed according to the length of the path, with the duration exactly [durationMs].
     */
    fun stroke(path: List<Pair<Double, Double>>, durationMs: Long, bow: Boolean = false, bounds: Pair<Int, Int>? = null): Stroke {
        require(path.size >= 2) { "a stroke needs at least two points" }
        val total = durationMs.coerceAtLeast(1)
        val r = random ?: return Stroke(uniform(path, total))
        val start = path.first()
        val end = path.last()
        val length = lengthOf(path)
        if (length < limits.stillPx) {
            val hold = (total * (1 + r.nextDouble(0.0, limits.holdStretch))).roundToLong()
            return Stroke(listOf(Point(start.first, start.second, 0), Point(end.first, end.second, hold)))
        }
        val t = (total * (1 + r.nextDouble(-limits.durationJitter, limits.durationJitter))).roundToLong().coerceAtLeast(1)
        val shape = if (bow && path.size == 2) {
            val c = Pace.control(start, end, Pace.bow(r, length, limits.bowFraction, limits.maxBowPx))
            (0..CURVE_SEGMENTS).map { Pace.bezier(start, c, end, it.toDouble() / CURVE_SEGMENTS) }
        } else path
        val endSpeed = if (t >= limits.dragMs) 0.0 else r.nextDouble(limits.flingEndSpeed.start, limits.flingEndSpeed.endInclusive)
        val step = Pace.pick(r, limits.sampleMs).coerceAtLeast(1)
        val n = ceil(t.toDouble() / step).toInt().coerceIn(1, limits.maxPoints - 1)
        val cum = cumulative(shape)
        val points = (0..n).map { i ->
            val tm = if (i == n) t else (t * i.toDouble() / n).roundToLong()
            val (x, y) = when (i) {
                0 -> start
                n -> end
                else -> at(shape, cum, cum.last() * progress(i.toDouble() / n, endSpeed))
            }
            Point(x, y, tm)
        }
        return Stroke(if (bounds == null) points else points.map { it.copy(x = it.x.coerceIn(0.0, bounds.first - 1.0), y = it.y.coerceIn(0.0, bounds.second - 1.0)) })
    }

    companion object {
        /** Tap and hold for the duration when no rhythm is added. */
        const val TAP_MS = 50L

        /** Split the arc into so many small segments and then select points according to timing. */
        private const val CURVE_SEGMENTS = 32

        /** No pauses, deviations, or radians. */
        val Instant = GesturePacing(null)

        /** Like the rhythm of human hands; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits()) = GesturePacing(random, limits)

        /**
         * Proportion of distance traveled when time reaches [u] (0:1): Three Hermites, starting speed 0, finishing speed [endSpeed] times the average speed (monotonic between 0:3).
         * [endSpeed] When set to 0, both ends are slow, the middle is fast, stopping steadily before raising the hand; When set to 1, release speed is the same as steady speed.
         */
        internal fun progress(u: Double, endSpeed: Double): Double {
            val u2 = u * u
            val u3 = u2 * u
            return (-2 * u3 + 3 * u2) + endSpeed * (u3 - u2)
        }

        private fun lengthOf(path: List<Pair<Double, Double>>): Double = cumulative(path).last()

        private fun cumulative(path: List<Pair<Double, Double>>): DoubleArray {
            val out = DoubleArray(path.size)
            for (i in 1 until path.size) out[i] = out[i - 1] + hypot(path[i].first - path[i - 1].first, path[i].second - path[i - 1].second)
            return out
        }

        /** The position when walking along the polyline [s]. */
        private fun at(path: List<Pair<Double, Double>>, cum: DoubleArray, s: Double): Pair<Double, Double> {
            var i = 1
            while (i < path.size - 1 && cum[i] < s) i++
            val seg = cum[i] - cum[i - 1]
            val f = if (seg <= 0) 1.0 else ((s - cum[i - 1]) / seg).coerceIn(0.0, 1.0)
            val (x0, y0) = path[i - 1]
            val (x1, y1) = path[i]
            return x0 + (x1 - x0) * f to y0 + (y1 - y0) * f
        }

        /** A stroke without rhythm: this is a given point, where time is distributed at a constant speed along a path (just like a system moving at a constant speed along a single path). */
        private fun uniform(path: List<Pair<Double, Double>>, total: Long): List<Point> {
            val cum = cumulative(path)
            val length = cum.last()
            return path.mapIndexed { i, (x, y) ->
                val t = when {
                    i == path.lastIndex -> total
                    length <= 0 -> 0L
                    else -> (total * cum[i] / length).roundToLong()
                }
                Point(x, y, t)
            }
        }
    }
}
