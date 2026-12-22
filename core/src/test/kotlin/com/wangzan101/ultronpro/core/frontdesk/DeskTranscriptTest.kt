package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskTranscriptTest {
    private val asked = Turn("I want you to compare three of the sweepers", "Okay, I'll check.", DeskTurn.STATUS, deskTasks = listOf("t1"), via = "Claude")
    private val report = Turn("", "It's over: Stones, P10, best suited.", DeskTurn.REPORT_STATUS, deskTasks = listOf("t1"))
    private val typed = Turn("Check the price again", "", DeskTurn.STATUS, note = "The model doesn't respond")

    private fun running(steps: Int) = DeskTaskView(
        "t2", "Check price", DeskTaskPhase.Running, "Open JD.com", null,
        steps = (1..steps).map { DeskStep("$it Step", it.toLong()) },
    )

    @Test fun wholeConversationGolden() {
        val text = DeskTranscript.render(
            listOf(
                DeskTranscript.Row(asked),
                DeskTranscript.Row(report, listOf(DeskTranscript.Item("f1", "- Sweeping robots. - md", 18_432), DeskTranscript.Item("p1", "Figure png", 2_400_000, "image"))),
                DeskTranscript.Row(typed),
            ),
            listOf(running(2)),
        )
        assertEquals(
            """
            User (via Claude): Compare me with three sweep robots
            - ULTRON-PRO:. - Okay, I'll check.
              started task_id t1
            ULTRON-PRO: is better than over: Stone P10.
            [task_id t1]
              file f1: ground sweep robot comparison. md (18 KB)
              image p1: Chart. png (2.3 MB)
            User:, check the price
            ULTRON-PRO could not reply: model not responding

            In progress:
            - task_id t2 · Check price · running · Step 1 → Step 2
            """.trimIndent(),
            text,
        )
    }

    @Test fun deskHistoryMarksWhereTheWordsCameFrom() {
        assertEquals("(via Claude)", DeskTranscript.user(asked))
        assertEquals("Check the price again", DeskTranscript.user(typed))
        assertEquals("It's over: Stones, P10, perfect. \n[task_id t1]", DeskTranscript.ultronpro(report))
    }

    @Test fun nothingNewAfterTheCursor() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(2)), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals("", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun changingOnlyTheAvailableAnswersWakesTheCaller() {
        fun asking(options: List<String>) = running(2).copy(
            state = DeskTaskPhase.NeedsYou, need = DeskNeed("Which color?", options),
        )
        val original = asking(listOf("Black", "White"))
        val cursor = DeskFeed.Cursor.decode(DeskFeed.cursor(emptyList(), listOf(original)).encode())
        for (options in listOf(listOf("Black", "Blue"), listOf("White", "Black"), emptyList())) {
            val current = listOf(asking(options))
            val delta = DeskFeed.since(emptyList(), current, cursor)
            assertTrue(delta.urgent)
            assertEquals(DeskBoard.render(current), delta.text)
            assertEquals("", DeskFeed.since(emptyList(), current, delta.cursor).text)
        }
    }

    @Test fun newStepsAreListedWithoutWakingTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val delta = DeskFeed.since(rows, listOf(running(4)), cursor)
        assertEquals("- task_id t2 Check price . new steps: 3 Step → 4 Step", delta.text)
        assertFalse(delta.urgent)
    }

    @Test fun aReportOrAQuestionWakesTheCaller() {
        val rows = listOf(DeskTranscript.Row(asked))
        val cursor = DeskFeed.cursor(rows, listOf(running(2)))
        val reported = DeskFeed.since(rows + DeskTranscript.Row(report), emptyList(), cursor)
        assertTrue(reported.urgent)
        assertTrue(reported.text.startsWith("ULTRON-PRO:. It's over"))
        val asking = running(2).copy(state = DeskTaskPhase.NeedsYou, need = DeskNeed("Which color?", listOf("Black", "White")))
        val question = DeskFeed.since(rows, listOf(asking), cursor)
        assertTrue(question.urgent)
        assertEquals("- task_id t2 · Price check · needs_you · I'm sorry. 1 Step → I'm sorry. 2 Step · waiting on the user for: Which color?? (options: Black | White)", question.text)
    }

    @Test fun lateTurnBeforeAnAlreadyDeliveredReportIsNotSkipped() {
        val seen = DeskTranscript.Row(report)
        val cursor = DeskFeed.cursor(listOf(seen), emptyList())
        val incoming = DeskTranscript.Row(asked)
        val delta = DeskFeed.since(listOf(incoming, seen), emptyList(), DeskFeed.Cursor.decode(cursor.encode()))
        assertEquals(DeskTranscript.row(incoming), delta.text)
        assertTrue(delta.urgent)
        assertEquals("", DeskFeed.since(listOf(incoming, seen), emptyList(), delta.cursor).text)
    }

    @Test fun editingOrReplacingATurnWithoutChangingTheCountDeliversItsNewVersion() {
        val original = DeskTranscript.Row(asked.copy(runId = "one"))
        val cursor = DeskFeed.cursor(listOf(original), emptyList())
        for (turn in listOf(original.turn.copy(outcome = "The result of the modification"), original.turn.copy(runId = "two"))) {
            val row = DeskTranscript.Row(turn)
            assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row), emptyList(), cursor).text)
        }
    }

    @Test fun identicalRowsWithoutRunIdsAreCountedSeparately() {
        val row = DeskTranscript.Row(asked)
        val cursor = DeskFeed.cursor(listOf(row), emptyList())
        assertEquals(DeskTranscript.row(row), DeskFeed.since(listOf(row, row), emptyList(), cursor).text)
    }

    @Test fun longConversationsBoundTheCursorAndResyncAfterOlderEdits() {
        val rows = (1..500).map { DeskTranscript.Row(asked.copy(runId = "run-$it")) }
        val encoded = DeskFeed.cursor(rows, emptyList()).encode()
        assertTrue(encoded.length < 1024)
        val cursor = DeskFeed.Cursor.decode(encoded)
        assertEquals("", DeskFeed.since(rows, emptyList(), cursor).text)
        val changed = listOf(DeskTranscript.Row(typed)) + rows.drop(1)
        assertTrue(DeskFeed.since(changed, emptyList(), cursor).text.startsWith("User:, check the price"))
    }

    @Test fun aShortenedConversationStartsOver() {
        val rows = listOf(DeskTranscript.Row(asked), DeskTranscript.Row(report))
        val cursor = DeskFeed.cursor(rows, emptyList())
        val delta = DeskFeed.since(rows.take(1), emptyList(), cursor)
        assertEquals(DeskTranscript.row(DeskTranscript.Row(asked)), delta.text)
        assertEquals(1, delta.cursor.turns)
    }

    @Test fun unreadableCursorIsNoCursor() {
        assertNull(DeskFeed.Cursor.decode("not a cursor"))
        assertNull(DeskFeed.Cursor.decode(null))
    }

    // Words that didn't go back (the last step of the model was wrong): the next round of outcome and note that was stored together, both words and reasons, and the same lines that were marked as failure on the interface
    @Test fun aReplyThatStoppedHalfwayKeepsTheReason() {
        val halfway = Turn("Open Settings", "Okay, I'll open it.", DeskTurn.STATUS, note = "Network connection failed", deskTasks = listOf("t1"), via = "Claude")
        assertEquals(
            """
            User (via Claude): Open settings
            Okay, I'll open it.
            ULTRON-PRO 1KT not finish its reply: network connection failed
              started task_id t1
            """.trimIndent(),
            DeskTranscript.row(DeskTranscript.Row(halfway)),
        )
        // The one who failed without saying a word is the same as the one who did
        assertEquals("User: Check the price again.\nUltronPro could not reply: The model doesn't respond.", DeskTranscript.row(DeskTranscript.Row(typed)))
    }

    @Test fun theFeedCarriesTheReasonWhenAReplyStoppedHalfway() {
        val halfway = DeskTranscript.Row(Turn("Open Settings", "Okay, I'll open it.", DeskTurn.STATUS, note = "Network connection failed"))
        val delta = DeskFeed.since(listOf(halfway), emptyList(), null)
        assertTrue(delta.urgent)
        assertEquals("User: Open Settings\nUltronPro: Okay.,I'll open it.\nUltronPro could not finish its reply: Network connection failed", delta.text)
    }
}
