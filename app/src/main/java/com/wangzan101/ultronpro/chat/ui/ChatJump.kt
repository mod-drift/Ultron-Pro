package com.wangzan101.ultronpro.chat.ui

/** A locative message location on the chat page. Rounds start from 0; steerIndex is the sequence number for this round of interjections. */
sealed interface ChatTarget {
    /** User bubbles; steerIndex is null, which means the first user message of this round. */
    data class Message(val turnIndex: Int, val steerIndex: Int?) : ChatTarget

    /** Answers completed or interrupted after interruption. */
    data class Reply(val turnIndex: Int, val steerIndex: Int, val interrupted: Boolean) : ChatTarget

    /** This round of document cards. */
    data class Files(val turnIndex: Int) : ChatTarget

    /** The results of this round are on the cards. When the front desk reports have a round number, search by number; the generated reply may be ranked before it. */
    data class Status(val turnIndex: Int, val runId: String? = null) : ChatTarget

    /** The line at the beginning of a voice call (skip from the call page's "Call History"). */
    data class Call(val callId: String) : ChatTarget
}

/** One-time redirect request. serial makes jumping to the same location twice in a row also counts as a new request. */
data class ChatJump(val conversationId: String, val target: ChatTarget, val serial: Long)
