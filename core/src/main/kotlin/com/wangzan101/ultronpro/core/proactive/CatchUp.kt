package com.wangzan101.ultronpro.core.proactive

/**
 * Unlock and Charge Supplement: Notifications still in the notification bar, only sent after the lock screen (and after the feature is enabled).
 * Messages sent before the lock screen have already been received in real time while unlocked; Not a single backlog item was collected before the feature was activated.
 */
object CatchUp {
    fun select(active: List<NoticeRecord>, enabledAtMs: Long, lastLockedAtMs: Long): List<NoticeRecord> {
        val since = maxOf(enabledAtMs, lastLockedAtMs)
        return active.filter { it.postedAtMs > since }.sortedBy { it.postedAtMs }
    }
}
