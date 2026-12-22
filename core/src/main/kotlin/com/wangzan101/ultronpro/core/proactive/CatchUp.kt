package com.wangzan101.ultronpro.core.proactive

/**
 * Retrieve after unlocking: Notifications that are still in the notification bar will only be sent after the screen is locked (and after the function is turned on).
 * The messages sent before locking the screen have been collected in real time in the unlocked state; none of the backlog that existed before the function was turned on will be collected.
 */
object CatchUp {
    fun select(active: List<NoticeRecord>, enabledAtMs: Long, lastLockedAtMs: Long): List<NoticeRecord> {
        val since = maxOf(enabledAtMs, lastLockedAtMs)
        return active.filter { it.postedAtMs > since }.sortedBy { it.postedAtMs }
    }
}
