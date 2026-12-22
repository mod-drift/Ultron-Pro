package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState

/** A change in the background task that is worthy of being known to the front desk; [taskId] is the number of this task. */
sealed interface DeskEvent {
    val taskId: String

    /** Started (including queuing for turn). */
    data class Started(override val taskId: String) : DeskEvent
    /** Ranked at the back, [position] starts from 1, indicating how many items are ahead. */
    data class Queued(override val taskId: String, val position: Int) : DeskEvent
    /** A sentence about what you are doing, the original words of the task (only remove the coordinates and harvest lines). */
    data class Progress(override val taskId: String, val line: String) : DeskEvent
    /** The task asks the user a question, and when [options] is non-empty, there are several options available. */
    data class NeedsAnswer(override val taskId: String, val prompt: String, val options: List<String>?) : DeskEvent
    /** Requires the user to take action on the mobile phone (confirm, take over, meet prerequisites). */
    data class NeedsAction(override val taskId: String, val kind: ActionKind) : DeskEvent
    /** The background has been completed and the answer has been given. [answer] is the complete original text. */
    data class Succeeded(override val taskId: String, val answer: String) : DeskEvent
    /** Failed; [progress] is written after the completion, and the progress has been confirmed before failure, and is not null. */
    data class Failed(override val taskId: String, val reason: String, val progress: String? = null) : DeskEvent
    /** Stopped; [note] is the explanation written after the end (what step was done before stopping), original text; it is null when nothing has been done or written. */
    data class Cancelled(override val taskId: String, val note: String? = null) : DeskEvent
}

/** Categories that require the user to take action: agree to an irreversible operation, take over the phone, and let the preconditions be met. */
enum class ActionKind { Confirm, Takeover, Prerequisite }

object DeskEvents {
    /**
     * Classify the task status change from [previous] to [next] as a foreground event; it is null if there is no change, or this change does not need to be known by the foreground.
     * [previous] is null to indicate seeing this task for the first time. Queuing is not judged from the status: the ranking is only known when initiating, and is given by the initiator [DeskEvent.Queued].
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

    /** If the progress description has words after cleaning and is different from the previous sentence after cleaning, the new progress is considered (only the difference in coordinates does not count as a change). */
    private fun progressLine(before: String?, after: String?): String? {
        val line = deskLine(after) ?: return null
        return line.takeIf { it != deskLine(before) }
    }
}
