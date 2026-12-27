package com.wangzan101.ultronpro.core.model.usage

/** Token budget range that users can set; null means no restrictions at the settings level. */
object TokenBudgetLimits {
    const val MIN = 10_000L
    const val MAX = 100_000_000L

    fun valid(value: Long): Boolean = value in MIN..MAX
}
