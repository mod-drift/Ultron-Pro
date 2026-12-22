package com.wangzan101.ultronpro.core.safety.guard

/**
 * Judgment rules for operating guards. Each rule looks at the same facts: the actual effect of the action, whether the content read is new, whether the tool is successful,
 * And which state the interface reaches after that; [OperationGuards] counts according to these facts, here only the count is changed to the given level. Pure function.
 *
 * When reaching a dead end, remind first (nudge): explain where the stuck is and give three ways out (change to a clearly different path, ask the user, hand over what you have and explain what is missing).
 * The last step of each ladder is stopped. It is only the final safety net. The threshold is far behind the reminder; the steps that slowly circle are limited by the upper limit of the number of steps of this task (see [lateStop]):
 *
 * | Signal | Reminder | Stop (Safety Net) |
 * |---|---|---|
 * | The action has no effect (effect is no_effect, or the interface remains unchanged after moving), continuous | 3, 6, 9 | 12 |
 * | Read it again when the page remains unchanged, but no new content is read | 5, 8 | 12 |
 * | Continuous failure (the 4th time to attach a way out) | 2, 4 | 8 |
 * | Unrecoverable failure | 1 | 3 |
 * | Return to the same state (not repeated when going in circles, it is said by the circle) | 3, 6 | 1/4 of the upper limit of steps (at least 10) |
 * | Circle between two or three states (number of complete circles) | 3, 4 | 1/5 of the upper limit of steps (at least 6) |
 * | N consecutive actions without reaching any new state | 8, 16 | 1/2 of the upper limit of steps (at least 24) |
 *
 * If you don’t know the upper limit of steps, press [DEFAULT_BUDGET].
 */
internal object GuardRules {
    /** Which level of the ladder is counted: [threshold] is the threshold of this level. */
    data class Rung(val threshold: Int, val severity: Severity)

    /** If I don’t know the upper limit of the number of steps for the task, I will count this number of steps. */
    const val DEFAULT_BUDGET = 60

    /** Ladder where action has no effect. */
    val NO_EFFECT_LADDER = listOf(3, 6, 9, 12)

    /** Ladder for rereading when the page has not changed. */
    val REREAD_LADDER = listOf(5, 8, 12)

    /** Ladder for consecutive failures; unrecoverable failures also press [UNRECOVERABLE_LADDER]. */
    val FAILURE_LADDER = listOf(2, 4, 8)
    val UNRECOVERABLE_LADDER = listOf(1, 3)

    /** After continuous failure until this time, the reminder will include a way out. */
    const val FAILURE_WAYS_OUT = 4

    /** Check the maximum number of states in a circle. */
    const val MAX_CYCLE = 3

    /** Ladder to return to the same state ([budget] is the upper limit of the number of steps for the task). */
    fun sameStateLadder(budget: Int?) = listOf(3, 6, lateStop(budget, 4, 10))

    /** The steps of the circle (number of complete turns). */
    fun cycleLadder(budget: Int?) = listOf(3, 4, lateStop(budget, 5, 6))

    /** The number of actions that have not reached the new state in a row. */
    fun noNewStateLadder(budget: Int?) = listOf(8, 16, lateStop(budget, 2, 24))

    /** Safety net threshold: 1/[divisor] of the upper limit of steps, at least [floor] (far after the reminder). */
    fun lateStop(budget: Int?, divisor: Int, floor: Int): Int = maxOf(floor, (budget ?: DEFAULT_BUDGET) / divisor)

    /**
     * Count [count] Which level has been reached on the ladder [ladder] (ascending order, stopping at the last level). It has not reached the first level, or this level ([warnedAt] is the threshold that has been reminded) has been warned, which is null;
     * Stop when it reaches the highest level and [canStop], otherwise it will remind you.
     */
    fun climb(count: Int, ladder: List<Int>, warnedAt: Int, canStop: Boolean): Rung? {
        val threshold = ladder.lastOrNull { count >= it } ?: return null
        if (threshold <= warnedAt) return null
        return Rung(threshold, if (threshold == ladder.last() && canStop) Severity.Stop else Severity.Warn)
    }

    /** At the end, it circles between [period] different states: [length] is the length at the end of this circle, and [rounds] is the number of complete circles. */
    data class Cycle(val period: Int, val length: Int) {
        val rounds: Int get() = length / period
    }

    /**
     * Whether each state that has been visited successively (different adjacent ones) ends in a circle between 2-[MAX_CYCLE] states: A B A B is 2 circles of 2 circles,
     * A B C A B C is 2 turns of 3 turns. The one that does not repeat at least one step is null; the longest one is taken when all several circle lengths are suitable.
     */
    fun cycle(trail: List<Long>): Cycle? {
        var best: Cycle? = null
        for (p in 2..MAX_CYCLE) {
            if (trail.size < p + 1) continue
            if (trail.takeLast(p).toSet().size != p) continue
            var len = p
            var i = trail.size - 1
            while (i - p >= 0 && trail[i] == trail[i - p]) { len++; i-- }
            if (len > p && (best == null || len > best.length)) best = Cycle(p, len)
        }
        return best
    }

    /** The level to be given when there are [consecutive] consecutive failures, of which [unrecoverable] times are unrecoverable; if not, it is null. */
    fun failures(consecutive: Int, unrecoverable: Int): Severity? = when {
        consecutive >= FAILURE_LADDER.last() || unrecoverable >= UNRECOVERABLE_LADDER.last() -> Severity.Stop
        consecutive >= FAILURE_LADDER.first() || unrecoverable >= UNRECOVERABLE_LADDER.first() -> Severity.Warn
        else -> null
    }
}
