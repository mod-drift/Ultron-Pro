package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState

/** Backend tasks are worth knowing about at least one change for the front office; [taskId] is the number of this task. */
sealed interface DeskEvent {
    val taskId: String

    /** Started doing it (including lining up for your turn). */
    data class Started(override val taskId: String) : DeskEvent
    /** Ranked last, [position] starts from 1, indicating how many items are ahead. */
    data class Queued(override val taskId: String, val position: Int) : DeskEvent
    /** A sentence about what you're doing, the exact words of the task (just remove coordinates and form a line). */
    data class Progress(override val taskId: String, val line: String) : DeskEvent
    /** When a task asks the user a question, [options] is optional when it is not null. */
    data class NeedsAnswer(override val taskId: String, val prompt: String, val options: List<String>?) : DeskEvent
    /** Require users to take action on their phones (confirm, take over, meet prerequisites). */
    data class NeedsAction(override val taskId: String, val kind: ActionKind) : DeskEvent
    /** The backend has already wrapped up and provided an answer, [answer] is the full original text. */
    data class Succeeded(override val taskId: String, val answer: String) : DeskEvent
    /** It was not accomplished; [progress] is the progress completed after closing and confirmed before failure; it is not null. */
    data class Failed(override val taskId: String, val reason: String, val progress: String? = null) : DeskEvent
    /** Stopped; [note] is the explanation added after the end (what step was reached before stopping); original text; Nothing has been done or written in, null. */
    data class Cancelled(override val taskId: String, val note: String? = null) : DeskEvent
}

/** Several types requiring user intervention: agreeing to a one-time irreversible operation, taking over the phone, and ensuring prerequisites are met. */
enum class ActionKind { Confirm, Takeover, Prerequisite }

object DeskEvents {
    /**
     * Change the task status from [previous] to [next] as a foreground event; No changes, or this time the change is null when the front desk doesn't know about it.
     * [previous] means null means this task is being seen for the first time. Queueing is not determined by status: only the initiator knows the rank, and the initiator gives it [DeskEvent.Queued].
     */
    fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? {
        if (previous == next) return null
        return when (next) {
            TaskState.Idle -> null
            is TaskState.Running -> when {
                previous == null || previous == TaskState.Idle || (previous is TaskState.Held && previous.reason.queued) ->
                    DeskEvent.Started(taskId)
                previous is TaskState.Running -> progressLine(previous.narration, next.narration)?.let { DeskEvent.Progress(taskId, it) }
                else -> null
            }
            is TaskState.WaitingInput -> DeskEvent.NeedsAnswer(taskId, next.prompt, next.options)
            is TaskState.WaitingConfirmation -> DeskEvent.NeedsAction(taskId, ActionKind.Confirm)
            is TaskState.WaitingTakeover -> DeskEvent.NeedsAction(taskId, ActionKind.Takeover)
            is TaskState.Held -> if (next.reason.needsYou) DeskEvent.NeedsAction(taskId, ActionKind.Prerequisite) else null
            is TaskState.Succeeded -> DeskEvent.Succeeded(taskId, next.answer)
            is TaskState.Failed -> DeskEvent.Failed(taskId, next.reason)
            TaskState.Cancelled -> DeskEvent.Cancelled(taskId)
        }
    }

    /** The progress statement only counts as new progress if there is text after cleaning and differs from the previous sentence after cleaning (only the coordinates remain unchanged). */
    private fun progressLine(before: String?, after: String?): String? {
        val line = deskLine(after) ?: return null
        return line.takeIf { it != deskLine(before) }
    }
}
