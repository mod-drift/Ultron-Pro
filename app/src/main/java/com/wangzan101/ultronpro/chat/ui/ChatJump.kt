package com.wangzan101.ultronpro.chat.ui

/** A locatable message location in the chat page. Rounds start from 0; stewardIndex is the serial number of this round of interrupts. */
sealed interface ChatTarget {
    /** User bubble; stewardIndex is null indicating the first user message of this round. */
    data class Message(val turnIndex: Int, val steerIndex: Int?) : ChatTarget

    /** A completed or interrupted answer after interrupting. */
    data class Reply(val turnIndex: Int, val steerIndex: Int, val interrupted: Boolean) : ChatTarget

    /** File cards for this round. */
    data class Files(val turnIndex: Int) : ChatTarget

    /** The result card for this round. If there is a round number in the front desk report, search by the number. The reply being generated may be ranked in front of it. */
    data class Status(val turnIndex: Int, val runId: String? = null) : ChatTarget

    /** The first line of a voice call (from the "call log" on the page) */
    data class Call(val callId: String) : ChatTarget
}

/** One-time jump request. serial allows two consecutive jumps to the same place to be counted as new requests. */
data class ChatJump(val conversationId: String, val target: ChatTarget, val serial: Long)
