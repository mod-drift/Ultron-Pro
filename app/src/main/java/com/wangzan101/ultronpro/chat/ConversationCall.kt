package com.wangzan101.ultronpro.chat

import kotlinx.serialization.Serializable

/**
 * A voice call in the conversation: the time when the call was connected, the time and reason for hanging up, and whether the call was connected.
 * Each turn spoken in the call is saved into the conversation as usual ([com.wangzan101.ultronpro.core.agent.Turn.callId] refers back to [id] here),
 * This record is only for interfaces.:The chat pages were written around those rounds. · 9:41"Closed call. · 3:12」,
 * The "call logs" at the top right corner of the page are listed. A line is drawn from the chat page, which is not a word.
 *
 * [endMs] is null: still in the call, or the app was killed during the call and did not have time to record the hang up.
 * [endReason] is an online value like [END_IDLE]; if you don’t know it, just hang up normally.
 */
@Serializable
data class ConversationCall(
    val id: String,
    val startMs: Long,
    val endMs: Long? = null,
    val endReason: String? = null,
    /** There are no rounds of dialogue in this channel; no lines in the chat pages are only one line "no words". */
    val spoke: Boolean = false,
) {
    val durationMs: Long? get() = endMs?.let { (it - startMs).coerceAtLeast(0) }

    companion object {
        const val END_HANGUP = "hangup"
        const val END_IDLE = "idle"
    }
}

/** Records are arranged according to the time of connection; new records with the same number replace the old ones (one record is recorded when connected, and completed when hung up). */
internal fun List<ConversationCall>.upsert(call: ConversationCall): List<ConversationCall> =
    (filterNot { it.id == call.id } + call).sortedBy { it.startMs }
