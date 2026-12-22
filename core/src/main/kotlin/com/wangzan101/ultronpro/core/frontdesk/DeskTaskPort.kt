package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Several things that the front desk can do for background tasks; the task number is the sub-session number of this task. */
interface DeskTaskPort {
    /**
     * Send a new task: [words] is the original user, [note] is the front desk note (both to the backstage) and hangs under [parentConversation].
     * [resultOf] is the result of which task is followed: the file handed over to the user is also put into the workspace of the new task.
     */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /**
     * To send a new task with a file (a sentence sent by the user with an attachment in the input box): first open a child session (hang under [parentConversation]),
     * [prepare] places the file in the working area of the sub-session, giving the original words to the background (to follow the file line if the user so wishes); it returns to null (file not put in)
     * Or delete the sub-session and do not send it when an error occurs. No explanation: This sentence does not go through the front-end model. Ports with files that are not supported return Failed.
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** Write down the name ([DeskTaskEntry.title]) given to this task when dispatching the order, and press it to take it back when reopening the conversation; the port without the name will do nothing. */
    fun named(taskId: String, title: String) {}

    /** The file assigned to the user for this task: a text document with the full text, and only the name. If not, it will be empty if it is not supported. To read the disk, do not call it in the main thread. */
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** The status of this task; null if the number is not recognized. */
    fun state(taskId: String): StateFlow<TaskState>?

    /** Follows the same run, each time giving what has actually been done so far. You can also subscribe when it has just been distributed and has not yet been registered. */
    fun actions(taskId: String): Flow<List<DeskStep>> = emptyFlow()

    /** What are you doing at this moment. The host can add the current actions, connectors and batch progress in the interface. */
    fun runningLine(state: TaskState.Running): String? =
        deskLine(state.narration) ?: deskLine(state.reason)

    /** Waiting for the user to agree to something. An app is sometimes a capability number, and only the host knows its display name. */
    fun confirmationPrompt(request: ConfirmationRequest): String = with(request) {
        listOfNotNull(action.name.takeUnless { action == IrrevAction.other }, target.takeUnless { it in content }, content, amount)
            .joinToString(" ")
    }

    /**
     * Run [runKey] Is the task being followed by this port running? If so, give the task number. Run a task later in a subsession
     * Does not count; port is null regardless of runtime.
     */
    fun followedTaskOf(runKey: String): String? = null

    /** The number (starting from 1) when it is still in the start queue; it is null when it has already started or is unknown. */
    fun queuePosition(taskId: String): Int?

    /** Add a sentence to the user for the task that you are doing; returns false if it is not accepted. */
    fun steer(taskId: String, words: String): Boolean

    /** Answers the question the task is asking; returns false if the task is not waiting for an answer. */
    fun answer(taskId: String, words: String): Boolean

    /** Cancel the task; return false if it has been completed or is not recognized. */
    fun cancel(taskId: String): Boolean

    /**
     * After this task ends with [end], add the explanation in its own session: What stopped is the step that was done before stopping, and what was not completed is the progress that was confirmed before failure.
     * The explanation is written after the completion. Here, wait until it is written (or cannot be written) before returning; if not, it is null. The front desk relies on it to bring the account back to the corresponding chat, and the sub-session itself is not shown to the user.
     */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

/** A file that the task is handed over to the user: [text] is the full text of the text document, if it is not text, it is null. */
data class DeskDocument(val name: String, val text: String?)

/** The result of order dispatch: started, placed at the back ([position] starts from 1), or not dispatched. */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
