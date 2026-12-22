package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.abs
import kotlin.random.Random

/**
 * Small and convenient actions when staying (pure logic, without touching the page): When people are waiting to turn the next page, they often slide the page down a little, and occasionally slide it back a little.
 * Only do it once you stay long enough ([Limits.minWaitMs]); do it 1-3 times ([Limits.count]), and scroll a small amount of the height of the viewport each time ([Limits.stepFraction]),
 * Mostly scroll down, occasionally ([Limits.upChance]) scroll back a little, but no more than the previous scroll; the sum of several times does not exceed [Limits.maxTotal] viewports,
 * Net movement does not exceed [Limits.maxNet] viewports. Time falls in the dwell, leaving a section before and after ([Limits.leadMs], [Limits.tailMs]).
 * Only scroll the page, no pointer movement, no hovering, no clicking.
 */
class IdleScroll(private val random: Random, val limits: Limits = Limits()) {
    /** Duration unit is milliseconds, amplitude unit is viewport height. */
    data class Limits(
        val minWaitMs: Long = 3_000L,
        val count: IntRange = 1..3,
        val stepFraction: ClosedFloatingPointRange<Double> = 0.06..0.16,
        val upChance: Double = 0.25,
        val maxTotal: Double = 0.45,
        val maxNet: Double = 0.3,
        val leadMs: Long = 800L,
        val tailMs: Long = 1_200L,
        /** At least this long between two clicks. */
        val gapMs: Long = 700L,
    )

    /** One click: Scroll [fraction] viewports (positively down) at [atMs] after the pause starts. */
    data class Step(val atMs: Long, val fraction: Double)

    /** How many times to do in one [waitMs] stay; if it is too short, it will be empty. */
    fun plan(waitMs: Long): List<Step> {
        val l = limits
        if (waitMs < l.minWaitMs) return emptyList()
        val room = waitMs - l.leadMs - l.tailMs
        if (room < 0) return emptyList()
        // How many times can be put down during the stay (at least gapMs should be separated between two times)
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
        // Time: Spread in the available section, sequenced, not close to gapMs
        val times = MutableList(fractions.size) { l.leadMs + random.nextLong(0, room + 1) }.sorted().toMutableList()
        for (i in 1 until times.size) times[i] = maxOf(times[i], times[i - 1] + l.gapMs)
        return fractions.indices.mapNotNull { i -> times[i].takeIf { it <= waitMs - l.tailMs }?.let { Step(it, fractions[i]) } }
    }

    private companion object {
        /** If it is smaller than this, it will not be done for a while (you can’t see it even if you roll it). */
        const val MIN_STEP = 0.02
    }
}
