package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.chat.ConversationCall

/**
 * The lines of voice conversations in the chat pages are in the light of words: the lines of conversation are always in the same cycle, and the lines of voice calls 9:41 are "over and over and over" 3:12;
 * The call without a word is only a line "speak to 0:05 without a word" and click on the connection to line up the conversation at the moment.
 */
internal sealed interface CallMark {
    val call: ConversationCall
    /** The line before the first round of conversation during the call; it is also the line for those who are still on the call, or have not spoken but have not hung up yet. */
    data class Start(override val call: ConversationCall) : CallMark
    /** The line after the last round mentioned in the call. */
    data class End(override val call: ConversationCall) : CallMark
    /** I didn’t say anything after hanging up: only this line. */
    data class Silent(override val call: ConversationCall) : CallMark
}

/** The key of this row in the list. Use [callStartKey] for the beginning line (and the silent line) to jump to it from the call record. */
internal val CallMark.key: String
    get() = when (this) {
        is CallMark.End -> "call-end-${call.id}"
        else -> callStartKey(call.id)
    }

internal fun callStartKey(callId: String) = "call-$callId"

/** The call line to be inserted before each round ([before] subscript by round), and the call line after all rounds ([tail]). */
internal class CallMarks(private val before: Map<Int, List<CallMark>>, val tail: List<CallMark>) {
    fun before(index: Int): List<CallMark> = before[index].orEmpty()
    fun isEmpty() = before.isEmpty() && tail.isEmpty()

    companion object {
        val None = CallMarks(emptyMap(), emptyList())
    }
}

/**
 * Arrange call rows according to the saved rounds ([Exchange.callId], [Exchange.atMs]) and call records.
 * - A call with rounds: start with the line before the first round and end with the line after the last round (if the call is not hung up yet, do not draw the end); even if the call record is lost, the beginning will still be drawn, and the first round will be taken at all times.
 * - A pass without a round: ranked in front of the first round saved after the connection; subsequent rounds not saved are ranked last.
 */
internal fun callMarks(exchanges: List<Exchange>, calls: List<ConversationCall>): CallMarks {
    if (calls.isEmpty() && exchanges.none { it.callId != null }) return CallMarks.None
    val byId = calls.associateBy { it.id }
    // (Place it in front of which round, sorting time, row); the subscript equal to the number of rounds is ranked last
    val placed = mutableListOf<Triple<Int, Long, CallMark>>()
    val segments = exchanges.withIndex().filter { it.value.callId != null }.groupBy { it.value.callId!! }
    segments.forEach { (id, rows) ->
        val first = rows.first().index
        val last = rows.last().index
        val call = byId[id] ?: ConversationCall(id, rows.first().value.atMs ?: 0L)
        placed += Triple(first, call.startMs, CallMark.Start(call))
        call.endMs?.let { placed += Triple(last + 1, it, CallMark.End(call)) }
    }
    calls.filter { it.id !in segments }.forEach { call ->
        val at = exchanges.indexOfFirst { ex -> ex.atMs.let { it == null || it > call.startMs } }.let { if (it < 0) exchanges.size else it }
        placed += Triple(at, call.startMs, if (call.endMs == null) CallMark.Start(call) else CallMark.Silent(call))
    }
    val sorted = placed.sortedWith(compareBy({ it.first }, { it.second }))
    val before = sorted.filter { it.first < exchanges.size }.groupBy({ it.first }, { it.third })
    return CallMarks(before, sorted.filter { it.first >= exchanges.size }.map { it.third })
}
