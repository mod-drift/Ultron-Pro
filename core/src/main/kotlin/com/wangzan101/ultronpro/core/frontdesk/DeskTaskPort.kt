package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Several things the front end can do with back-end tasks; The task number is the subsession number of this task. */
interface DeskTaskPort {
    /**
     * Assign a new task: [words] is the user's original words, [note] is the front-end supplement (both are handed over separately to the backend), hung under [parentConversation].
     * [resultOf] is the result of the next task: the file handed to the user is placed in the workspace of the new task.
     */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /**
     * Assign a new task to bring a file (a message sent by the user with attachments in the input box): start a subsession first (hang under [parentConversation]),
     * [prepare] Put the file into the subsession's workspace and provide the original message to the backend (the user's message followed by the file line); It returns null (file not inserted)
     * Or delete sub-sessions or discard them when errors occur. No explanation: This sentence does not go through the front-end model. Port with files is not supported to return to Failed.
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** Record the name given to this task when assigning the order ([DeskTaskEntry.title]), and press it to pick it up when restarting the conversation; Ports without names do nothing. */
    fun named(taskId: String, title: String) {}

    /** The file assigned to the user for this task is: a text document with the full text, and only the name for the rest. Empty when none or not supported. If you need to read the disk, don't set it on the main thread. */
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** The status of this task; Null when this number is not recognized. */
    fun state(taskId: String): StateFlow<TaskState>?

    /** Follow the same run, each time presenting what has actually been done so far. You can subscribe even when dispatched and haven't registered yet. */
    fun actions(taskId: String): Flow<List<DeskStep>> = emptyFlow()

    /** What is happening at this moment? The host can add the current action, connector, and batch progress statements on the interface. */
    fun runningLine(state: TaskState.Running): String? =
        deskLine(state.narration) ?: deskLine(state.reason)

    /** Waiting for users to agree to something. Sometimes the app is a capability number, and only the host knows its display name. */
    fun confirmationPrompt(request: ConfirmationRequest): String = with(request) {
        listOfNotNull(action.name.takeUnless { action == IrrevAction.other }, target.takeUnless { it in content }, content, amount)
            .joinToString(" ")
    }

    /**
     * Run [runKey] is the task running that this port is following; if so, provide the task number. A subsession of a task that runs again afterward
     * It does not count; Port is non-runtime null.
     */
    fun followedTaskOf(runKey: String): String? = null

    /** What position is in the start queue (starting from 1); Null when started or unknown. */
    fun queuePosition(taskId: String): Int?

    /** Add a message to the task you're working on; Returns false if not accepted. */
    fun steer(taskId: String, words: String): Boolean

    /** Answer the question being asked by the task; The task did not return false while waiting for an answer. */
    fun answer(taskId: String, words: String): Boolean

    /** Cancel the task; Returns false when closed or unknown. */
    fun cancel(taskId: String): Boolean

    /**
     * After ending the task with [end], it added a statement in its own conversation: what stopped was what step was made before stopping; what wasn't done was the progress confirmed before failure.
     * The explanation is written only after the conclusion; here it waits until it is finished (or fails) before returning; Not null. The front end uses it to bring instructions back to their assigned chats, while subsessions themselves are not visible to users.
     */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

/** A file assigned to the user: [text] is the full text of the text document; non-text is null. */
data class DeskDocument(val name: String, val text: String?)

/** Assignment result: started, ranked behind ([position] starting from 1), or failed to deliver. */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
