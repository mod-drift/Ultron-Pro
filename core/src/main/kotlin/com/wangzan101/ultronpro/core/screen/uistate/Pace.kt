package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

/**
 * Web mouse ([com.wangzan101.ultronpro.core.cap.web.cdp.InputPacing]) and mobile gestures ([com.wangzan101.ultronpro.core.cap.phone.GesturePacing])
 * Common rhythm elements: bounded random values within intervals, slightly curved secondary Beziers, slow at both ends and fast in the middle.
 */
object Pace {
    /** [r] randomly pick one (including both ends); If the interval has only one value, it is the same. */
    fun pick(random: Random, r: LongRange): Long = if (r.first >= r.last) r.first else random.nextLong(r.first, r.last + 1)

    /** [r] randomly takes an integer (including both ends). */
    fun pick(random: Random, r: IntRange): Int = if (r.first >= r.last) r.first else random.nextInt(r.first, r.last + 1)

    /** The angle by which the arc deviates from the straight line: not exceeding the distance [fraction], nor exceeding [[maxPx]; Randomly (with sign) direction. */
    fun bow(random: Random, dist: Double, fraction: Double, maxPx: Double): Double =
        min(dist * fraction, maxPx) * random.nextDouble(-1.0, 1.0)

    /** Control points of the quadratic Bezier: [from], [[to] The midpoint of the line connecting lines is offset along the normal [bow]. When two points coincide, it is the midpoint. */
    fun control(from: Pair<Double, Double>, to: Pair<Double, Double>, bow: Double): Pair<Double, Double> {
        val (x0, y0) = from
        val (x1, y1) = to
        val dist = hypot(x1 - x0, y1 - y0)
        if (dist == 0.0) return (x0 + x1) / 2 to (y0 + y1) / 2
        return (x0 + x1) / 2 - (y1 - y0) / dist * bow to (y0 + y1) / 2 + (x1 - x0) / dist * bow
    }

    /** The point of the quadratic Bessel at [t] (0:1). */
    fun bezier(from: Pair<Double, Double>, control: Pair<Double, Double>, to: Pair<Double, Double>, t: Double): Pair<Double, Double> {
        val u = 1 - t
        return (u * u * from.first + 2 * u * t * control.first + t * t * to.first) to
            (u * u * from.second + 2 * u * t * control.second + t * t * to.second)
    }

    /** Slow at both ends, fast in the middle (smoothstep): 0→0, 1→1, both ends at 0. */
    fun ease(t: Double) = t * t * (3 - 2 * t)
}
