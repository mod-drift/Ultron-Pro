package com.wangzan101.ultronpro.core.model.usage

/** The user-settable Token budget range; null means no limit at the setting level. */
object TokenBudgetLimits {
    const val MIN = 10_000L
    const val MAX = 100_000_000L

    fun valid(value: Long): Boolean = value in MIN..MAX
}
