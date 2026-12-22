package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.agent.TaskState

/**
 * Read-only entry to be used by the web console. Separate from [RemoteTasks]: the task entry only recognizes tasks handed over by the computer.
 * What you see here are the conversations and running tasks on the phone, which are read from the existing conversation storage and task center on the App side without saving a new copy.
 */
interface RemoteCompanion {
    /** The most recent conversations are listed first; conversations without content are not listed. */
    fun conversations(limit: Int): List<RemoteConversation>

    /** The turn of a dialogue; returns null if the dialogue does not exist. If [from] is less than 0, take the last segment. */
    fun conversation(id: String, from: Int, limit: Int): RemoteConversationPage?

    /** Tasks currently running, queued, or waiting for the user, including those initiated on the mobile phone. */
    fun running(): List<RemoteRunning>

    companion object {
        const val DEFAULT_LIST = 20
        const val MAX_LIST = 50
        const val DEFAULT_PAGE = 8
        const val MAX_PAGE = 10
        /** The turn-out page of from is used to indicate "take the last paragraph". */
        const val TAIL = -1
        // One page can have up to 10 rounds, and the total upper limit of each round is about 35 KB (estimated based on CJK of 3 bytes/UTF-16 unit),
        // The entire page is left in the relay monolith of 1K2KT; the cut-off field is marked by truncated.
        const val MAX_USER_TEXT = 2_000
        const val MAX_OUTCOME = 4_000
        const val MAX_NOTE = 500
        const val MAX_STEER = 500
        const val MAX_STEERS = 10
        const val MAX_TITLE = 200
        const val MAX_GOAL = 1_000
        const val MAX_PROGRESS = 500
        const val MAX_RUNNING = 20
    }
}

data class RemoteConversation(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val pinnedAtMs: Long? = null,
    val turnCount: Int = 0,
)

data class RemoteConversationPage(
    val id: String,
    val title: String,
    val total: Int,
    val from: Int,
    val turns: List<RemoteTurn>,
)

/** One round of dialogue; overly long fields are truncated and marked [truncated]. */
data class RemoteTurn(
    val index: Int,
    val userText: String,
    val outcome: String,
    val status: String,
    val note: String? = null,
    val runId: String? = null,
    val steers: List<String> = emptyList(),
    val truncated: Boolean = false,
)

/** A running task, the status follows [RemoteStatus]. */
data class RemoteRunning(
    val conversationId: String,
    val goal: String,
    val status: String,
    val runId: String? = null,
    val step: Int? = null,
    val progress: String? = null,
    val question: String? = null,
    val options: List<String> = emptyList(),
    val needsYou: Boolean = false,
    val truncated: Boolean = false,
)

/** Keep the surrogate pair when truncating the text (emoji will not be cut into half), and add an ellipsis at the end if it is cut. */
object RemoteText {
    data class Clipped(val text: String, val truncated: Boolean)

    fun clip(text: String, max: Int): Clipped {
        if (text.length <= max) return Clipped(text, false)
        var end = max.coerceAtLeast(0)
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end -= 1
        return Clipped(text.substring(0, end) + "…", true)
    }
}

/**
 * Convert the task status on the mobile phone to the console. Pure function, placed in core:App, only provides the conversation number, target and current status.
 * How to read the status and how much to truncate are all in one place. The Web client and other clients in the future will not have different opinions.
 */
object RemoteRunningView {
    fun of(conversationId: String, goal: String, state: TaskState, runId: String? = null): RemoteRunning {
        val status = RemoteStatus.of(state)
        var step: Int? = null
        var progress: String? = null
        var question: String? = null
        var options: List<String> = emptyList()
        var needsYou = false
        when (state) {
            is TaskState.Running -> {
                step = state.step
                progress = state.narration ?: state.reason ?: state.note
            }
            is TaskState.Held -> {
                progress = state.reason.why.ifBlank { state.reason.code }
                needsYou = state.reason.needsYou
            }
            is TaskState.WaitingInput -> {
                question = state.prompt
                options = state.options.orEmpty()
                needsYou = true
            }
            is TaskState.WaitingConfirmation -> {
                progress = state.request.app
                needsYou = true
            }
            is TaskState.WaitingTakeover -> {
                progress = state.message.ifBlank { state.reason }
                needsYou = true
            }
            TaskState.Idle -> Unit
            is TaskState.Terminal -> Unit
        }
        val shownGoal = RemoteText.clip(goal, RemoteCompanion.MAX_GOAL)
        val shownProgress = progress?.let { RemoteText.clip(it, RemoteCompanion.MAX_PROGRESS) }
        val shownQuestion = question?.let { RemoteText.clip(it, RemoteCompanion.MAX_PROGRESS) }
        return RemoteRunning(
            conversationId = conversationId,
            goal = shownGoal.text,
            status = status,
            runId = runId,
            step = step,
            progress = shownProgress?.text,
            question = shownQuestion?.text,
            options = options.take(RemoteCompanion.MAX_STEERS),
            needsYou = needsYou,
            truncated = shownGoal.truncated || shownProgress?.truncated == true || shownQuestion?.truncated == true,
        )
    }
}
