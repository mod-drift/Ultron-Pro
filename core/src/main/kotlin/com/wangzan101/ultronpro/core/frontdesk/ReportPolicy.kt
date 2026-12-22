package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState

/**
 * Which task events should be proactively announced by the front desk: starting, queuing, asking the user to answer or take action, and ending (if the order is dispatched and started on the spot, the start will not be reported and will be filtered out by [FrontDesk]); if the user cancels it himself, it will only be announced when there is an explanation (bring the explanation back to the chat);
 * The progress will not be mentioned in [progressQuietMs] after the last report of the same task, so as not to keep talking about it; when the user asks about the progress, the front desk will answer according to the task board, and will not be released here.
 * [shouldReport] returns true, it is deemed to have been reported this time, and the time will be restarted from this moment.
 */
class ReportPolicy(private val clock: () -> Long, private val progressQuietMs: Long = 90_000) {
    private val lastReportAt = HashMap<String, Long>()

    @Synchronized
    fun shouldReport(event: DeskEvent): Boolean {
        val report = when (event) {
            // Users stop: they only bring back chats when they say they're done before they stop
            is DeskEvent.Cancelled -> event.note != null
            is DeskEvent.Progress -> quietPassed(event.taskId)
            else -> true
        }
        when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed, is DeskEvent.Cancelled -> forget(event.taskId)
            else -> if (report) lastReportAt[event.taskId] = clock()
        }
        return report
    }

    private fun quietPassed(taskId: String): Boolean {
        val last = lastReportAt[taskId] ?: return true
        return clock() - last >= progressQuietMs
    }

    /** The completed task will no longer have progress, and the record will be cleared. */
    private fun forget(taskId: String) {
        lastReportAt -= taskId
    }

    companion object {
        /**
         * When there is no entrance to continue (no one is watching this conversation) and the report can only be done in detail, should this message be sent as a notification: if it is completed, if it is not completed, or if the prerequisites are not met, it will not be sent if the user stops it;
         * The start, queue, and progress will not be posted, so as not to disturb the user (it is up to you to decide which lines to write in the session). Those that require the user to answer, confirm, and accept are only written back to the conversation: the task itself will send the message with a reply box and
         * The "you need to handle" notification for confirmation, taking over buttons, which is the same thing as the front desk, and the preconditions are not sent any further reminders, so they are sent by the front desk.
         */
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress -> false
            is DeskEvent.NeedsAnswer -> false
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            is DeskEvent.Succeeded, is DeskEvent.Failed -> true
            // The user stopped it: only wrote back the session, and no further notice was sent
            is DeskEvent.Cancelled -> false
        }

        /** When the task followed by the front desk ends with [end], will the front desk tell the ending? Not what was canceled by the user, but the rest (consistent with [shouldReport]). */
        fun saysEnding(end: TaskState.Terminal): Boolean = end != TaskState.Cancelled
    }
}
