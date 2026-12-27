package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.general.NOTICES_READ
import com.wangzan101.ultronpro.core.learn.memory.TaskMemory
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryRecorder
import com.wangzan101.ultronpro.core.run.record.RunEvent

/**
 * Whether a notification was read during a run, and if so, what was left in the inter-session summary. Pure function.
 *
 * "Read" means the original notification text has reached the model: this time the run has been called notices_read, or the conversation contains a notification reminder
 * ([com.wangzan101.ultronpro.core.agent.NoticeTurn], the original text of the reminder is mentioned above.) Only the part where you bring the 'From Notification' section when starting work
 * Induction ([ObservedContext]) does not count—in that case, almost every task in the non-conservative file counts, and the summary is basically closed.
 */
object NoticeRuns {
    /** [noticeTurnInContext]: This dialogue contains a notification reminding you of that round. */
    fun readNotices(events: List<RunEvent>, noticeTurnInContext: Boolean): Boolean =
        noticeTurnInContext || events.any { it is RunEvent.Activity && it.label == NOTICES_READ }

    /**
     * What should the cross-session summary of this run (the one recorded by [TaskMemoryRecorder.record]) be saved: if you read the notification, only keep the conclusion word,
     * No text left in the answer or explanation—the reply usually relays the notification, and if the task after the summary is found, it can no longer be seen as the notification.
     * Objective (in the user's own words) and steps to retain: The notification reading step does not remember the target or generate the original text read.
     */
    fun summary(task: TaskMemory, events: List<RunEvent>, noticeTurnInContext: Boolean): TaskMemory =
        if (readNotices(events, noticeTurnInContext)) task.copy(conclusion = TaskMemoryRecorder.outcome(events)) else task
}
