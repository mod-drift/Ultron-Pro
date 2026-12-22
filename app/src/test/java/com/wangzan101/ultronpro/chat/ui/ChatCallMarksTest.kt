package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.chat.ConversationCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCallMarksTest {
    private fun turn(at: Long, callId: String? = null) =
        Exchange("Ask $at", emptyList(), ExchangeStatus.Done("Answer $at", null), live = false, callId = callId, atMs = at)

    private fun List<CallMark>.keys() = map { it.key }

    @Test
    fun `The rounds started and ended in one line and another.`() {
        val call = ConversationCall("a", 150L, 400L, ConversationCall.END_HANGUP, spoke = true)
        val list = listOf(turn(100), turn(200, "a"), turn(300, "a"), turn(500))
        val marks = callMarks(list, listOf(call))
        assertEquals(listOf("call-a"), marks.before(1).keys())
        assertTrue(marks.before(2).isEmpty())
        assertEquals("The line ends in the back of the last round of the conversation", listOf("call-end-a"), marks.before(3).keys())
        assertTrue(marks.tail.isEmpty())
    }

    @Test
    fun `Still on the phone.,The call ends at the end.`() {
        val list = listOf(turn(100), turn(200, "a"))
        val live = callMarks(list, listOf(ConversationCall("a", 150L)))
        assertEquals(listOf("call-a"), live.before(1).keys())
        assertTrue(live.tail.isEmpty())
        val ended = callMarks(list, listOf(ConversationCall("a", 150L, 300L, spoke = true)))
        assertEquals(listOf("call-end-a"), ended.tail.keys())
    }

    @Test
    fun `Call without a word, press the intermission time to line up.,No more rounds, no more.`() {
        val list = listOf(turn(100), turn(300))
        val silent = ConversationCall("s", 200L, 205L)
        val marks = callMarks(list, listOf(silent))
        assertEquals(listOf(CallMark.Silent(silent)), marks.before(1))
        val late = ConversationCall("t", 400L, 405L)
        assertEquals(listOf(CallMark.Silent(late)), callMarks(list, listOf(late)).tail)
        val ongoing = ConversationCall("u", 400L)
        assertEquals("The empty phone that's still on starts", listOf(CallMark.Start(ongoing)), callMarks(list, listOf(ongoing)).tail)
    }

    @Test
    fun `I'll start with the phone records.,The first round of the day.`() {
        val marks = callMarks(listOf(turn(100), turn(200, "x")), emptyList())
        val start = marks.before(1).single()
        assertTrue(start is CallMark.Start)
        assertEquals(200L, start.call.startMs)
    }

    @Test
    fun `I don't paint anything without a call.`() {
        assertTrue(callMarks(listOf(turn(100)), emptyList()).isEmpty())
    }

    @Test
    fun `Phone flow list key,Jump to the line where the call starts.`() {
        val call = ConversationCall("a", 150L, 400L, spoke = true)
        val list = listOf(turn(100), turn(200, "a"))
        val marks = callMarks(list, listOf(call))
        val keys = chatItemKeys(list, kept = null, phoneSetupRow = null, hasBlocked = false, calls = marks)
        val start = keys.indexOf("call-a")
        assertTrue(start > keys.indexOf("u0") && start < keys.indexOf("u1"))
        assertEquals("call-end-a", keys.last())
        assertEquals("call-a", chatTargetKey(list, ChatTarget.Call("a")))
        assertEquals(keys.size, chatItemCount(list, kept = null, phoneSetupRow = null, hasBlocked = false, calls = marks))
    }

    @Test
    fun `Only one call that didn't speak was empty.`() {
        val marks = callMarks(emptyList(), listOf(ConversationCall("s", 1L, 5L)))
        val keys = chatItemKeys(emptyList(), kept = null, phoneSetupRow = null, hasBlocked = false, calls = marks)
        assertEquals(listOf("call-s"), keys)
    }
}
