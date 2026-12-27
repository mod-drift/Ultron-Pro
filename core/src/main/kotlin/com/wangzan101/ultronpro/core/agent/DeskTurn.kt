package com.wangzan101.ultronpro.core.agent

/**
 * The turn-in for the front desk to write into the conversation (chatting or calling when going to the front desk): if the front desk responds automatically, it is not the result of backend tasks.
 * - [STATUS]: The user said something, and the front desk replied (possibly a task was assigned casually, with the assigned task recorded at [Turn.deskTasks]);
 * - [REPORT_STATUS]: Backend tasks have changed; the front end says a report (if there are no users).
 * Both are normal replies and not "unfinished"; When handing it over to the model, say it as a front-end reply (see [Conversation.context]).
 */
object DeskTurn {
    const val STATUS = "desk"
    const val REPORT_STATUS = "desk_report"

    /** The [Turn.runId] prefix for the chat page frontend turn: only used to recognize this round (matching between interface and saved versions), with no corresponding run records. */
    const val RUN_PREFIX = "desk:"

    fun isDesk(t: Turn): Boolean = t.status == STATUS || t.status == REPORT_STATUS

    /** The reason the front desk didn't come back this round and didn't record it when it was assigned ([Turn.note]); Normal replies are null. */
    fun failure(t: Turn): String? = t.note?.takeIf { t.status == STATUS }
}
