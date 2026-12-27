package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.abs
import kotlin.random.Random

/**
 * Small gestures when pausing (purely logical, not touching the page): When waiting to turn to the next page, people often scroll down a bit or occasionally back a bit.
 * Only do it once for a long enough stay ([Limits.minWaitMs]); Do 1–3 rolls ([[Limits.count]), each rolling a small segment of the viewing port height ([[Limits.stepFraction]),
 * Mostly downward, occasionally ([Limits.upChance]) a bit backward, but the backward does not exceed the roll downward; A few clicks add up to no more than [Limits.maxTotal] viewports,
 * Net movement does not exceed [Limits.maxNet] viewports. The time falls during the stop, with sections left before and after ([[Limits.leadMs], [[Limits.tailMs]).
 * Only scroll the page, do not move the pointer, hover, or tap.
 */
class IdleScroll(private val random: Random, val limits: Limits = Limits()) {
    /** Duration: milliseconds; amplitude: viewport height. */
    data class Limits(
        val minWaitMs: Long = 3_000L,
        val count: IntRange = 1..3,
        val stepFraction: ClosedFloatingPointRange<Double> = 0.06..0.16,
        val upChance: Double = 0.25,
        val maxTotal: Double = 0.45,
        val maxNet: Double = 0.3,
        val leadMs: Long = 800L,
        val tailMs: Long = 1_200L,
        /** At least this long time has passed between the two strikes. */
        val gapMs: Long = 700L,
    )

    /** Down: After the pause starts, roll [fraction] viewports (downward). */
    data class Step(val atMs: Long, val fraction: Double)

    /** How many reps are performed in a single [waitMs] stop; Too short is empty. */
    fun plan(waitMs: Long): List<Step> {
        val l = limits
        if (waitMs < l.minWaitMs) return emptyList()
        val room = waitMs - l.leadMs - l.tailMs
        if (room < 0) return emptyList()
        // How many times can you put down during the stay (at least a gapMs between two hits)
        val fits = (room / l.gapMs + 1).toInt()
        val n = random.nextInt(l.count.first, l.count.last + 1).coerceAtMost(fits).coerceAtLeast(1)
        var total = 0.0
        var net = 0.0
        val fractions = mutableListOf<Double>()
        repeat(n) { i ->
            val size = random.nextDouble(l.stepFraction.start, l.stepFraction.endInclusive)
            val up = i > 0 && net > 0 && random.nextDouble() < l.upChance
            val f = if (up) -minOf(size, net) else minOf(size, l.maxNet - net)
            if (abs(f) < MIN_STEP || total + abs(f) > l.maxTotal) return@repeat
            fractions += f
            total += abs(f)
            net += f
        }
        // Time: Spread evenly in the available segment, then arrange the sequence, with gaps between the two moves not close to the gapMs
        val times = MutableList(fractions.size) { l.leadMs + random.nextLong(0, room + 1) }.sorted().toMutableList()
        for (i in 1 until times.size) times[i] = maxOf(times[i], times[i - 1] + l.gapMs)
        return fractions.indices.mapNotNull { i -> times[i].takeIf { it <= waitMs - l.tailMs }?.let { Step(it, fractions[i]) } }
    }

    private companion object {
        /** If it's less than this little, don't do it all at once (you can't tell even if you leave). */
        const val MIN_STEP = 0.02
    }
}
