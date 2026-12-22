package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.general.NOTICES_READ
import com.wangzan101.ultronpro.core.learn.memory.TaskMemory
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryRecorder
import com.wangzan101.ultronpro.core.run.record.RunEvent

/**
 * Whether the notification has been read in a run, and what is left in the cross-session summary if it has been read. Pure function.
 *
 * "Readed" means that the original text of the notice was in the hands of the model: this operation was transferred to notices_read, or there was a reminder in this conversation
 * The one where work started with a "notice"
 * Summary ([ObservedContext]) does not count - in that case, almost every task in the non-conservative file will count, and summary will be turned off.
 */
object NoticeRuns {
    /** [noticeTurnInContext]: There is a notification reminder for this round in this conversation. */
    fun readNotices(events: List<RunEvent>, noticeTurnInContext: Boolean): Boolean =
        noticeTurnInContext || events.any { it is RunEvent.Activity && it.label == NOTICES_READ }

    /**
     * How should the cross-session summary of this run (the one recorded by [TaskMemoryRecorder.record]) be saved: For those who have read the notification, only the ending word will be left in the conclusion.
     * No text of answer or reason is left - most of the answers paraphrase the content of the notice, and it can be found in the tasks after the summary. At that time, it is no longer obvious that it comes from the notice.
     * Aims (in the user ' s own words) and steps: Read the notice without remembering the object or producing the original text.
     */
    fun summary(task: TaskMemory, events: List<RunEvent>, noticeTurnInContext: Boolean): TaskMemory =
        if (readNotices(events, noticeTurnInContext)) task.copy(conclusion = TaskMemoryRecorder.outcome(events)) else task
}
