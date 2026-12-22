package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.chat.ConversationCall
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn as ChatTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Text aggregation of a voice call: each complete utterance of the user starts one round ([onUser]), and the assistant is between the two utterances of the user
 * All of this goes to the wheel's answer ([onAssistant]); go to the same storage entrance with the chat and write back the launch session.
 * Save while speaking when [writeScope] is given: The user starts to speak the next sentence, and the previous round is finished. It is written into the conversation on the spot. If the App is killed during the call, only the round that is being spoken will be lost;
 * When the session ends ([close]), write what has not been written yet. I didn’t write it until the end in one go.
 *
 * Assembly: The user/assistant transliteration callback (only final) of the session orchestration is fed in; [conversationId] is the one who initiated this call
 * session (null when opened directly from the capsule and no session is initiated, no writing back); [appendTurn] connects to the round-by-round writing of the conversation storage.
 *
 * Call record: When connected ([onConnected]), record a [ConversationCall] for the conversation, and when it ends ([close]), add the hang-up time, reason and whether there was any conversation;
 * Each round written into the conversation is accompanied by [callId], and the chat page draws the start and end lines of the call accordingly. Those that were not connected will not be recorded.
 */
class VoiceCallTranscript(
    private val conversationId: () -> String?,
    private val appendTurn: suspend (conversationId: String, turn: ChatTurn) -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /** The scope that is saved while talking (longer-lived than the call, the assembly method is for the application level); when null, it is only written in [close]. */
    private val writeScope: CoroutineScope? = null,
    /** The number of this call is recorded in the call record and each round. */
    val callId: String = java.util.UUID.randomUUID().toString(),
    /** Write a call record (replace the old one with the same number). */
    private val recordCall: suspend (conversationId: String, call: ConversationCall) -> Unit = { _, _ -> },
) {
    /** A round of Q&A: what the user asked, what the assistant answered (multiple paragraphs spelled out in rows), the time of the question (milliseconds), and the task number sent by the front desk in this round. */
    data class Turn(val question: String, val answer: String, val at: Long, val tasks: List<String> = emptyList())

    private val lock = Any()
    private val done = mutableListOf<Turn>()
    private var open: Turn? = null
    private var closed = false

    /** The completed turn (subscript in [done]) handed over to the writing coroutine; the writing coroutine writes one by one in order. */
    private val queue = Channel<Pair<String, Int>>(Channel.UNLIMITED)
    private var writer: Job? = null

    /** So many items in [done] have already been written (or are not worth writing, or have been skipped); writing coroutines and [close] are only pushed back. */
    @Volatile private var written = 0

    /** The time of connection; if not connected, it is null. */
    private var connectedAt: Long? = null
    private var startWrite: Job? = null

    /** Connected: record the time of connection (it will not change after reconnecting), and record a call that has not yet ended for the session. */
    fun onConnected(at: Long) {
        val record = synchronized(lock) {
            if (closed || connectedAt != null) return
            connectedAt = at
            ConversationCall(callId, at)
        }
        val id = conversationId() ?: return
        val scope = writeScope ?: return
        startWrite = scope.launch { withContext(NonCancellable) { recordCall(id, record) } }
    }

    /** The user said a complete sentence: close the previous round and open a new round. Blanks are ignored. */
    fun onUser(text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            if (closed) return
            open?.let {
                done += it
                handOver(done.lastIndex)
            }
            open = Turn(text.trim(), "", nowMillis())
        }
    }

    /** The assistant said something: go into the same round of answers; the user has not spoken (such as a greeting) before they form an empty question round. Blanks are ignored. */
    fun onAssistant(text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            if (closed) return
            val current = open
            open = if (current == null) Turn("", text.trim(), nowMillis())
            else current.copy(answer = if (current.answer.isEmpty()) text.trim() else current.answer + "\n" + text.trim())
        }
    }

    /** This round the front desk sent a task: write it down in the current round, and you can pick it up when the session is reopened after writing it back. Ignored when not on turn. */
    fun onTask(taskId: String) {
        synchronized(lock) {
            if (closed) return
            val current = open ?: return
            if (taskId !in current.tasks) open = current.copy(tasks = current.tasks + taskId)
        }
    }

    /** The finished round is handed over to the writing coroutine (called in the lock); when there is no writing scope or no session is initiated, it is left to [close]. */
    private fun handOver(index: Int) {
        val scope = writeScope ?: return
        val id = conversationId() ?: return
        if (writer == null) {
            writer = scope.launch {
                for ((conversation, i) in queue) {
                    val turn = synchronized(lock) { done[i] }
                    if (worthWriting(turn)) withContext(NonCancellable) { appendTurn(conversation, chatTurn(turn)) }
                    written = i + 1
                }
            }
        }
        queue.trySend(id to index)
    }

    /** All rounds up to this moment, including the round that has not yet been answered. */
    fun turns(): List<Turn> = synchronized(lock) { done + listOfNotNull(open) }

    /**
     * Write back at the end of the session: Write the rounds of questions and answers one by one into the initiating session, only write once——
     * No more writing is done at the end of the repetition; the ending is written as usual when the call coroutine field is canceled (NonCancellable),
     * The assembly formula can be adjusted directly in finally at the end of the call. The Sky Questioning Wheel (only the assistant spoke, such as a pure greeting) is not written;
     * There is no answer to the question, and there is no task assignment round (it hangs up before answering) and is not written - the empty outcome chat bubble is meaningless;
     * Write down the round in which the task was assigned, and bring the task number.
     */
    suspend fun close(endReason: String = ConversationCall.END_HANGUP) {
        val (writing, id) = synchronized(lock) {
            if (closed) return
            closed = true
            queue.close()
            writer to conversationId()
        }
        val endedAt = nowMillis()
        withContext(NonCancellable) {
            // After writing the program and handing it over to it, it doesn't matter: write the rest of it
            writing?.join()
            if (id == null) return@withContext
            turns().drop(written).filter(::worthWriting).forEach { appendTurn(id, chatTurn(it)) }
            // After passing, we'll finish the article and finish it
            val start = connectedAt ?: return@withContext
            startWrite?.join()
            recordCall(id, ConversationCall(callId, start, endedAt, endReason, spoke = turns().any(::worthWriting)))
        }
    }

    private fun worthWriting(turn: Turn) = turn.question.isNotBlank() && (turn.answer.isNotBlank() || turn.tasks.isNotEmpty())

    private fun chatTurn(turn: Turn) =
        ChatTurn(userText = turn.question, outcome = turn.answer, status = DeskTurn.STATUS, atMs = turn.at, deskTasks = turn.tasks, callId = callId)
}
