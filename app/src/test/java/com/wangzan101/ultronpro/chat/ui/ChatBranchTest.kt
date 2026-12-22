package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.AttachedPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.settings.ui.models.Page

/** Which message can be branched by long pressing: only the answers have been answered, and there are no tasks running in this conversation. */
class ChatBranchTest {
    private fun exchange(status: ExchangeStatus) = Exchange("Question", emptyList(), status, live = false)

    @Test fun aFinishedAnswerCanBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("Answer", null)), exchange(ExchangeStatus.Working))
        assertEquals(0, branchableTurn(exchanges, "r0", blocked = false))
    }

    @Test fun failedAndCancelledTurnsCanBranch() {
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Failed("Error"))), "r0", blocked = false))
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "r0", blocked = false))
    }

    @Test fun userMessagesSteersAndStatusCardsCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("Answer", null)))
        assertNull(branchableTurn(exchanges, "u0", blocked = false))
        assertNull(branchableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(branchableTurn(exchanges, "selectable-answer", blocked = false))
        assertNull(branchableTurn(exchanges, "r", blocked = false))
        assertNull(branchableTurn(exchanges, "r9", blocked = false))
    }

    @Test fun unfinishedTurnsCannotBranch() {
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Working)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.WaitingUnlock)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Queued("Line up"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsInput("Question", null))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Paused("Hold on"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsTakeover("Payments", "Please take over"))), "r0", blocked = false))
    }

    @Test fun aConversationWithARunningTaskCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("Answer", null)))
        assertNull(branchableTurn(exchanges, "r0", blocked = true))
    }

    @Test fun onlyUserMessagesCanRetry() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("Answer", null)))
        assertEquals(0, retryableTurn(exchanges, "u0", blocked = false))
        assertNull(retryableTurn(exchanges, "r0", blocked = false))
        assertNull(retryableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(retryableTurn(exchanges, "u1", blocked = false))
        assertNull(retryableTurn(exchanges, "u", blocked = false))
        assertNull(retryableTurn(exchanges, "u0", blocked = true))
        assertNull(retryableTurn(listOf(exchange(ExchangeStatus.Done("Answer", null)).copy(goal = " ")), "u0", blocked = false))
    }

    /** The user cannot ask again if this round is not over: the menu is not displayed, which is consistent with the judgment after clicking. */
    @Test fun unfinishedTurnsCannotRetry() {
        listOf(
            ExchangeStatus.Working, ExchangeStatus.WaitingUnlock, ExchangeStatus.Queued("Line up"),
            ExchangeStatus.NeedsInput("Question", null), ExchangeStatus.Paused("Hold on"), ExchangeStatus.NeedsTakeover("Payments", "Please take over"),
        ).forEach { status ->
            val exchanges = listOf(exchange(status))
            assertNull(retryableTurn(exchanges, "u0", blocked = false))
            assertFalse(canRetryAt(exchanges, 0, blocked = false))
        }
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Failed("Error"))), "u0", blocked = false))
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "u0", blocked = false))
    }

    /** The key judgment used for menus and the turn judgment used for actions are the same: if it can be displayed, it will be done, if it cannot be done, it will not be displayed. */
    @Test fun menuAndActionAgree() {
        val statuses = listOf(ExchangeStatus.Done("Answer", null), ExchangeStatus.Working, ExchangeStatus.Queued("Line up"), ExchangeStatus.Cancelled())
        for (status in statuses) for (blocked in listOf(true, false)) for (goal in listOf("Question", " ")) {
            val exchanges = listOf(exchange(status).copy(goal = goal))
            assertEquals(canBranchAt(exchanges, 0, blocked), branchableTurn(exchanges, "r0", blocked) != null)
            assertEquals(canRetryAt(exchanges, 0, blocked), retryableTurn(exchanges, "u0", blocked) != null)
        }
    }

    @Test fun retryTextKeepsOnlyWhatTheUserWrote() {
        assertEquals("Help me change it", retryText("Help me change it"))
        assertEquals(
            "Help me change it",
            retryText("> [Quoting your earlier reply]\n> Before.\n\nHelp me change it."),
        )
        assertEquals("", retryText("Annex: /workspace/inbox/a.pdf (1 KB)"))
        assertEquals("", retryText("[[screen:s1]]"))
        val page = AttachedPage.compose(AttachedPage.Page("https://a.example/", "Page", "Selected Words"), "Help me change it")
        assertEquals("Help me change it", retryText(page))
        // Small application page-sparing: enter the original word in the original box when re-questioning, without the invisible mark before and after value (otherwise press more when deleting)
        assertEquals("Milk", retryText("Cha " + com.wangzan101.ultronpro.core.miniapp.PageValues.mark("Milk")))
        assertFalse(needsReattach(page))
        assertTrue(needsReattach("[[screen:s1]] \n, help me look"))
        assertTrue(needsReattach("Look at this \n attachment: /workspace/inbox/a.pdf"))
        assertFalse(needsReattach("Text"))
    }

    @Test fun editableMessagePartsRoundTripsMetadataWhenEditingWordsAndQuote() {
        val page = AttachedPage.Page("https://example.com/doc", "Docs", "selected")
        val quote = com.wangzan101.ultronpro.core.agent.QuoteMessage.Quote(
            com.wangzan101.ultronpro.core.agent.QuoteMessage.From.UltronPro,
            "earlier answer",
        )
        val inner = com.wangzan101.ultronpro.core.agent.AttachmentLines.compose(
            com.wangzan101.ultronpro.core.screen.user.UserScreenMessage.compose("s1", "old question"),
            listOf("/workspace/inbox/a.pdf" to "2 KB"),
        )
        val raw = AttachedPage.compose(page, com.wangzan101.ultronpro.core.agent.QuoteMessage.compose(quote, inner))

        val parts = EditableMessageParts.parse(raw)
        assertEquals(page, parts.page)
        assertEquals(quote, parts.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), parts.files)
        assertEquals(listOf("s1"), parts.screens)
        assertEquals("old question", parts.words)
        assertTrue(parts.canSave(""))

        val recomposed = parts.compose("updated question", null)
        val reparsed = EditableMessageParts.parse(recomposed)
        assertEquals(page, reparsed.page)
        assertNull(reparsed.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), reparsed.files)
        assertEquals(listOf("s1"), reparsed.screens)
        assertEquals("updated question", reparsed.words)

        // This sentence without the attachment line: the web page, reference, and screen are all there, and the file line is sent back with the attachment.
        val bare = EditableMessageParts.parse(parts.withoutFiles())
        assertEquals(page, bare.page)
        assertEquals(quote, bare.quote)
        assertTrue(bare.files.isEmpty())
        assertEquals(listOf("s1"), bare.screens)
        assertEquals("old question", bare.words)

        val plainParts = EditableMessageParts.parse("plain text")
        assertFalse(plainParts.canSave("   "))
        assertTrue(plainParts.canSave("new text"))
    }
}
