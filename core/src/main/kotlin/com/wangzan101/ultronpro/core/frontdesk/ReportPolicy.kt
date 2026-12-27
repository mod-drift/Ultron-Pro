package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState

/**
 * Which task events should the front desk proactively state: start, queue, require user response or action, and finish all state (if the assignment starts on the spot, the start is not reported and filtered out by [FrontDesk]); Users only say when they have an explanation (bring the explanation back to the chat);
 * If you have progressed for the same task, don't mention it within [progressQuietMs] after the last report, so you don't keep nagging; When users ask about progress, the front desk responds via the task board, not relying on this place to get through.
 * [shouldReport] Returning true means the report has been reported this time, and the timing is restarted from that moment.
 */
class ReportPolicy(private val clock: () -> Long, private val progressQuietMs: Long = 90_000) {
    private val lastReportAt = HashMap<String, Long>()

    @Synchronized
    fun shouldReport(event: DeskEvent): Boolean {
        val report = when (event) {
            // User pauses themselves: only bring the chat back to the chat after explaining what they accomplished before stopping; if not, don't say anything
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

    /** Completed tasks will no longer have progress, and the records will be cleared. */
    private fun forget(taskId: String) {
        lastReportAt -= taskId
    }

    companion object {
        /**
         * If there is no entry point (no one is watching the conversation) and the report can only be made as a backup, should this issue be sent as a notification: if completed, not completed, or if prerequisites are not met, the user will stop and not send it;
         * Start, queue, and progress are not posted, so users are not disturbed (which lines to write in the conversation are decided by Hou Feng). For tasks requiring users to answer, confirm, or take over, only write back to the session: the task itself will send that message with a reply box
         * The confirmation and takeover buttons for "Need Your Attention" notification are sent again by the front desk, resulting in two items for the same matter; Prerequisite tasks do not send additional reminders, so they are issued by the front end.
         */
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress -> false
            is DeskEvent.NeedsAnswer -> false
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            is DeskEvent.Succeeded, is DeskEvent.Failed -> true
            // The user stopped it themselves: the instructions only write back to the session, without sending further notice
            is DeskEvent.Cancelled -> false
        }

        /** When the task following the frontend ends with [end], will the frontend state this ending: if the user cancels it themselves, they will say all others (same as [shouldReport]). */
        fun saysEnding(end: TaskState.Terminal): Boolean = end != TaskState.Cancelled
    }
}
