package com.wangzan101.ultronpro.core.trigger

/** Native user plan management; The host is responsible for persistence and rearranging the alarm clock. */
interface ScheduleAdmin {
    fun list(threadId: String): List<TriggerDefinition>
    fun setEnabled(threadId: String, id: String, enabled: Boolean): Boolean
    fun remove(threadId: String, id: String): Boolean
    fun reschedule(threadId: String, id: String, atMs: Long): Boolean
    fun runNow(threadId: String, id: String): Boolean
    /** Save the fully edited identical plan; The host re-checks the current ownership and keeps the latest execution ledger. */
    fun edit(threadId: String, id: String, change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? = null
}

data class EditedSchedule(val plan: TriggerDefinition, val scheduled: Scheduled)

/**
 * After saving a scheduled task: [onTime] If false, it means the system does not allow a timely alarm (it may not be on time or wake up when the time arrives);
 * At this point, [userNotified] asks whether this time the user was actually prompted to enable it.
 */
data class Scheduled(val onTime: Boolean, val userNotified: Boolean = false, val reminderNotificationsBlocked: Boolean = false)
