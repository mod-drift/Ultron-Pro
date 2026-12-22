package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.frontdesk.DeskNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerQuestionsTest {
    private val written = mutableListOf<Pair<String, Turn>>()
    private val questions = OwnerQuestions(
        write = { id, turn -> written += id to turn },
        askedLine = { question, notified -> "Question: $question" + if (notified) "" else "(notification turned off)" },
        answeredLine = { "Other Organiser" },
        withdrawnLine = { "Withdrawn" },
    )

    @Test fun theQuestionLandsInTheOwnersConversation() {
        questions.open("chat-1", "Can we change it to Sunday?", notified = true) {}
        val (id, turn) = written.single()
        assertEquals("chat-1", id)
        assertEquals("", turn.userText)
        assertEquals("Q: Can we change it to Sunday?", turn.outcome)
        assertEquals(DeskNotifier.STATUS, turn.status)
    }

    @Test fun theNextMessageInThatConversationAnswersAndTheNotificationReplyIsThenIgnored() {
        val answers = mutableListOf<String>()
        val handle = questions.open("chat-1", "What time is it?", notified = true) { answers += it }
        assertFalse(questions.answerIn("chat-2", "Seven o'clock"))
        assertTrue(questions.answerIn("chat-1", "Seven o'clock"))
        assertEquals(listOf("Seven o'clock"), answers)
        assertEquals("Seven o'clock", written.last().second.userText)
        assertEquals("Other Organiser", written.last().second.outcome)
        // Whichever comes first counts, the problem has been cleared
        assertFalse(questions.answer(handle.token, "Eight o'clock"))
        assertFalse(questions.answerIn("chat-1", "Nine o'clock"))
        assertNull(questions.question(handle.token))
        assertEquals(listOf("Seven o'clock"), answers)
    }

    @Test fun aNotificationReplyWinsAndIsRecordedInTheConversationToo() {
        val answers = mutableListOf<String>()
        val handle = questions.open("chat-1", "You want a room?", notified = true) { answers += it }
        assertTrue(questions.answer(handle.token, "Don't"))
        assertEquals(listOf("Don't"), answers)
        assertEquals("Don't", written.last().second.userText)
        assertFalse(questions.answerIn("chat-1", "Yes"))
    }

    @Test fun aCallWithoutAnOwnerConversationOnlyAnswersThroughTheNotification() {
        val answers = mutableListOf<String>()
        val handle = questions.open(null, "How many?", notified = true) { answers += it }
        assertTrue(written.isEmpty())
        assertEquals("How many?", questions.question(handle.token))
        assertTrue(questions.answer(handle.token, "Four"))
        assertEquals(listOf("Four"), answers)
        assertTrue(written.isEmpty())
    }

    @Test fun aQuietQuestionSaysSoInTheConversation() {
        questions.open("chat-1", "What time is it?", notified = false) {}
        assertEquals("Question: What time is it?", written.single().second.outcome)
    }

    @Test fun cancelledQuestionsTakeNoAnswer() {
        val handle = questions.open("chat-1", "What time is it?", notified = true) { error("no answer after cancel") }
        questions.cancel(handle.token)
        assertFalse(questions.answerIn("chat-1", "Seven o'clock"))
        assertFalse(questions.answer(handle.token, "Seven o'clock"))
        assertEquals(1, written.size)
    }

    @Test fun blankAnswersDoNotCount() {
        val handle = questions.open("chat-1", "What time is it?", notified = true) { error("blank is not an answer") }
        assertFalse(questions.answerIn("chat-1", "  "))
        assertFalse(questions.answer(handle.token, ""))
        assertEquals("What time is it?", questions.question(handle.token))
    }

    // The phone is dead and the question is still pending: the line "repeated" in the session is replaced by the words "repeated" and then the words are given to the front desk as a response
    @Test fun aQuestionLeftOpenAtHangupIsWithdrawnInTheConversation() {
        val handle = questions.open("chat-1", "Do you want some spicy?", notified = true) { error("no answer after hangup") }
        questions.withdraw(handle.token)
        assertEquals(listOf("Q: Should I make it hot?", "Withdrawn"), written.map { it.second.outcome })
        assertEquals("", written.last().second.userText)
        assertEquals(DeskNotifier.STATUS, written.last().second.status)
        assertFalse(questions.answerIn("chat-1", "Add"))
        // Reverted, withdrawn, not written again
        questions.withdraw(handle.token)
        val answered = questions.open("chat-1", "What time is it?", notified = true) {}
        assertTrue(questions.answerIn("chat-1", "Seven o'clock"))
        questions.withdraw(answered.token)
        assertEquals(4, written.size)
        // There's no place to write a phone call without a session
        questions.withdraw(questions.open(null, "How many?", notified = true) {}.token)
        assertEquals(4, written.size)
    }
}
