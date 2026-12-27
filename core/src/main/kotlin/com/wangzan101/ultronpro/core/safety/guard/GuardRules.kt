package com.wangzan101.ultronpro.core.safety.guard

/**
 * Rules for determining the Operation Guard. Each rule looks at the same fact: the actual effect of the action, whether the content read is new, whether the tool is effective,
 * And what state the interface will reach afterward; [OperationGuards] Count according to these facts; here only the count is replaced with the level that should be given. Pure function.
 *
 * When entering a dead end, first remind (nudge): clearly state where the stuck is, and offer three ways out (switch to a clearly different path, ask the user, hand over what you already have, and explain what is missing).
 * Only the last step of each staircase stops; it is merely the last safety net, with the threshold long after the reminder; The few slow detours are limited by the number of steps for this mission (see [lateStop]):
 *
 * | Signal | Reminder | Stop (safety net) |
 * |---|---|---|
 * | Actions have no effect (effect is no_effect, or the interface remains unchanged after moving), continuous | 3、6、9 | 12 |
 * | Read again when the page hasn't changed, but no new content is found 5、8 | 12 |
 * | Consecutive failures (from the 4th attempt onward, the exit route is attached) | 2、4 | 8 |
 * | Unrecoverable failure | 1 | 3 |
 * | Return to the same state (do not repeat when circling; the one in circles speaks) | 3、6 | 1/4 of the step limit (at least 10) |
 * | Circling between two or three states (total number of turns) | 3、4 | 1/5 (at least 6) of the step limit
 * | N consecutive actions have not reached any new state | 8、16 | Half of the step limit (at least 24) |
 *
 * If you don't know the step limit, use [DEFAULT_BUDGET].
 */
internal object GuardRules {
    /** Count which step of the ladder has been reached: [threshold] is the threshold of that step. */
    data class Rung(val threshold: Int, val severity: Severity)

    /** If you don't know the maximum number of steps for a task, count it as this many steps. */
    const val DEFAULT_BUDGET = 60

    /** Steps without effect are not effective. */
    val NO_EFFECT_LADDER = listOf(3, 6, 9, 12)

    /** Reload ladder when the page remains unchanged. */
    val REREAD_LADDER = listOf(5, 8, 12)

    /** A staircase of consecutive failures; For unrecoverable failures, click [UNRECOVERABLE_LADDER]. */
    val FAILURE_LADDER = listOf(2, 4, 8)
    val UNRECOVERABLE_LADDER = listOf(1, 3)

    /** Failing in a row until this time, the reminder includes a way out. */
    const val FAILURE_WAYS_OUT = 4

    /** At most, you can see how many states you can see per lap. */
    const val MAX_CYCLE = 3

    /** Return to the same state of the steps ([budget] is the step limit for the task). */
    fun sameStateLadder(budget: Int?) = listOf(3, 6, lateStop(budget, 4, 10))

    /** Circular steps (total number of laps). */
    fun cycleLadder(budget: Int?) = listOf(3, 4, lateStop(budget, 5, 6))

    /** A ladder of actions that have not reached a new state in a row. */
    fun noNewStateLadder(budget: Int?) = listOf(8, 16, lateStop(budget, 2, 24))

    /** Safety net threshold: 1/[divisor] of the step limit, at least [floor] (long after the reminder). */
    fun lateStop(budget: Int?, divisor: Int, floor: Int): Int = maxOf(floor, (budget ?: DEFAULT_BUDGET) / divisor)

    /**
     * Count which level [count] has reached on the ladder [ladder] (ascending order, with the last level stopped). Not yet reaching the first level, or this level ([warnedAt] is the threshold already reminded) has been reminded to be null;
     * Stop at the highest level and [canStop], otherwise remind you.
     */
    fun climb(count: Int, ladder: List<Int>, warnedAt: Int, canStop: Boolean): Rung? {
        val threshold = ladder.lastOrNull { count >= it } ?: return null
        if (threshold <= warnedAt) return null
        return Rung(threshold, if (threshold == ladder.last() && canStop) Severity.Stop else Severity.Warn)
    }

    /** The end circles between [period] states: [length] is the length of the last of that loop, and [rounds] is how many full laps have been walked. */
    data class Cycle(val period: Int, val length: Int) {
        val rounds: Int get() = length / period
    }

    /**
     * The ends of each state (adjacent different) are cyclical between 2–[MAX_CYCLE]: A B A B is 2 cycles of 2 cycles,
     * A B C A B C is 3 times in a circle with 2 laps. If there is no repeat of at least one step, null; When all the circle lengths fit, the longest one is taken.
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

    /** The level to be given when [consecutive] consecutive failures occur and the number of unrecoverable [unrecoverable] times is unrecoverable; If not reached, it is null. */
    fun failures(consecutive: Int, unrecoverable: Int): Severity? = when {
        consecutive >= FAILURE_LADDER.last() || unrecoverable >= UNRECOVERABLE_LADDER.last() -> Severity.Stop
        consecutive >= FAILURE_LADDER.first() || unrecoverable >= UNRECOVERABLE_LADDER.first() -> Severity.Warn
        else -> null
    }
}
