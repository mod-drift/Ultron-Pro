package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** ULTRON-PRO spreads the distance between two words to 12dp (8dp between several pieces in the same round); if there is a user, there will be no extra space between words. */
class TurnGapTest {
    private fun desk(goal: String, reply: String) =
        Exchange(goal, emptyList(), ExchangeStatus.Done(reply, null), live = false, deskReply = reply)

    @Test
    fun anotherTurnWithoutUserWordsStandsApart() {
        val list = listOf(desk("Question", "Article I"), desk("", "Reporting"), desk("", "Go on"), desk("Ask again", "Answer again"))
        assertEquals(0.dp, turnGapAbove(list, 0))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 1))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 2))
        assertEquals(0.dp, turnGapAbove(list, 3))
    }
}
