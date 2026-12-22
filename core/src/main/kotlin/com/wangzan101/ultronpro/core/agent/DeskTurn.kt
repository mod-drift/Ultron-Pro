package com.wangzan101.ultronpro.core.agent

/**
 * The round when the front desk writes into the conversation (when chatting or calling the front desk): If the front desk replies by itself, it is not the result of running out of the background task.
 * - [STATUS]: The user said something, and the front desk responded (maybe the order was dispatched, and the task dispatched was recorded in [Turn.deskTasks]);
 * - [REPORT_STATUS]: There are changes in background tasks, a report from the front desk (without user).
 * Both are normal responses, not "unfinished"; the model is given to the front desk (see [Conversation.context]).
 */
object DeskTurn {
    const val STATUS = "desk"
    const val REPORT_STATUS = "desk_report"

    /** The [Turn.runId] prefix of the front round of the chat page: is only used to identify this round (the one on the interface matches the one saved), and there is no corresponding running record. */
    const val RUN_PREFIX = "desk:"

    fun isDesk(t: Turn): Boolean = t.status == STATUS || t.status == REPORT_STATUS

    /** The reason why the front desk did not come back this round and did not send the message successfully ([Turn.note]); if the message was answered normally, it is null. */
    fun failure(t: Turn): String? = t.note?.takeIf { t.status == STATUS }
}
