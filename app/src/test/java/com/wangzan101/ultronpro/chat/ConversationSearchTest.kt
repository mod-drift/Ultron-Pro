package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationSearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun summary(id: String, title: String, updatedAt: Long = 0L, pinnedAt: Long? = null) =
        ConversationSummary(id, title, updatedAt, pinnedAt)

    private fun hits(store: ConversationStore, query: String, candidates: List<ConversationSummary> = store.list()) =
        runBlocking { store.search.search(query, candidates) }

    private fun ids(store: ConversationStore, query: String) =
        hits(store, query).hits.map { it.id }

    @Test fun titleMatchesNeedsEveryTermInTitle() {
        val store = ConversationStore(tmp.newFolder())
        val all = listOf(summary("a", "Hangzhou Travel Plan"), summary("b", "Hangzhou"), summary("c", "Travel"))
        assertEquals(listOf("a"), store.search.titleMatches("Hangzhou, plan", all).map { it.id })
        assertEquals(emptyList<String>(), store.search.titleMatches("Hangzhou Conference", all).map { it.id })
    }

    @Test fun termsOfSplitsOnWhitespaceAndDropsBlanks() {
        assertEquals(listOf("Hangzhou", "West Lake"), ConversationSearch.termsOf("  Hangzhou \t West Lake  "))
        assertEquals(emptyList<String>(), ConversationSearch.termsOf("   "))
        assertEquals(8, ConversationSearch.termsOf((1..12).joinToString(" ")).size)
        // Full-width spaces and NBSP are also counted as separation; only one repeated word is left
        assertEquals(listOf("Hangzhou", "West Lake"), ConversationSearch.termsOf("Lake \u3000 West, Hangzhou"))
        assertEquals(listOf("a", "b"), ConversationSearch.termsOf("a\u00A0b"))
        assertEquals(listOf("foo", "bar"), ConversationSearch.termsOf("foo foo bar"))
    }

    @Test fun fullWidthSpaceAndNbspSeparateTerms() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Hangzhou West Lake", "Good", "succeeded"))
        assertEquals(listOf("a"), ids(store, "Lake \u3000 West, Hangzhou"))
        assertEquals(listOf("a"), ids(store, "Lake \u00A0 West, Hangzhou"))
    }

    /** For users, only the part displayed on the bubble is searched, which is the same as the sidebar title: the attachment line, web page description, quoted header, and screen line are not displayed; the determined ending code is not searched either. */
    @Test fun searchesOnlyWhatTheChatPageShows() {
        val store = ConversationStore(tmp.newFolder())
        val withFile = AttachmentLines.compose("Look at this contract", listOf("/workspace/inbox/ Contract.pdf" to "2 KB"))
        val onPage = AttachedPage.compose(AttachedPage.Page("https://example.com/a", "Page", "Selected"), "What's this page about?")
        val quoting = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "It's raining tomorrow afternoon"), "What about the day after tomorrow?")
        store.append("a", Turn(withFile, "Okay", "succeeded", result = "done"))
        store.append("b", Turn(onPage, "It's about the weather", "succeeded"))
        store.append("c", Turn("Check the weather", "Clear", "succeeded", steers = listOf(quoting)))
        store.append("d", Turn(UserScreenMessage.compose("s1", "What's this button on the screen for?"), "Yes", "succeeded"))
        store.append("e", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/IMG_0001.jpg" to "2 MB")), "Copy that", "succeeded"))
        store.setTitle("e", "Photos")
        //The candidate title is the same as the sidebar, first remove the attachment line and web page description (ChatDrawer)
        val shown = store.list().map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        fun found(q: String) = hits(store, q, shown).hits.map { it.id }
        for (q in listOf("workspace", "inbox", "KB", "Annex", "done", "browser", "Title", "End of page", "Quoting", "https", "screen", "IMG", "jpg")) {
            assertEquals(q, emptyList<String>(), found(q))
        }
        // Shows the following: words, filenames, website, selected words, quotes
        assertEquals(listOf("a"), found("Contract pdf"))
        assertEquals(listOf("b"), found("example.com"))
        assertEquals(listOf("b"), found("Selected"))
        assertEquals(listOf("c"), found("It's raining tomorrow afternoon"))
        assertEquals(listOf("c"), found("The day after tomorrow"))
    }

    /** When only the attachment is sent in the first sentence, the title is the title or the name of the attachment. The fragment will still be given when the subsequent words hit. */
    @Test fun aFirstMessageWithoutWordsDoesNotHideLaterSnippets() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/a.jpg" to "2 MB")), "Copy that", "succeeded"))
        store.append("a", Turn("What kind of flowers are these in the picture?", "It's the season", "succeeded"))
        store.setTitle("a", "Photos")
        val hit = hits(store, "Photos").hits.single()
        assertTrue(hit.inTitle)
        assertEquals("What kind of flowers are these in the picture?", hit.snippet)

        // When only one document, title is the filename, no more re-number the file as a snift
        store.append("b", Turn(AttachmentLines.compose("", listOf("/workspace/inbox/ Contract.pdf" to "20 KB")), "Copy that", "succeeded"))
        store.setTitle("b", "Contract pdf")
        assertEquals(null, hits(store, "Contracts").hits.single().snippet)
    }

    @Test fun findsChineseBodyTextAcrossTurns() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Get me a ticket", "The authentication code never passes", "failed"))
        store.append("b", Turn("Check the weather", "Tomorrow is clear", "succeeded"))

        val found = hits(store, "Authentication Code")
        assertEquals(listOf("a"), found.hits.map { it.id })
        assertFalse(found.hits.single().inTitle)
        assertNotNull(found.hits.single().snippet)
    }

    @Test fun searchesSteersAndAssistantAnswers() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Tickets", "I've bought it", "succeeded", steers = listOf("Turn it into a window")))
        assertEquals(listOf("a"), ids(store, "- Against the window"))
        assertEquals(listOf("a"), ids(store, "Buy it"))
    }

    @Test fun everyTermMustAppearButTheyMayBeInDifferentPlaces() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check Hangzhou", "West Lake is a lot of people", "succeeded"))
        store.append("b", Turn("Check Hangzhou", "It's a nice day", "succeeded"))
        assertEquals(listOf("a"), ids(store, "Hangzhou West Lake"))
        assertEquals(emptyList<String>(), ids(store, "Hangzhou Huangshan"))
    }

    @Test fun ignoresCase() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Book a FLIGHT", "Done", "succeeded"))
        assertEquals(listOf("a"), ids(store, "flight"))
        assertEquals(listOf("a"), ids(store, "FLIGHT"))
    }

    @Test fun ranksTitleHitsBeforeBodyHits() {
        val store = ConversationStore(tmp.newFolder())
        store.append("title", Turn("Something else", "Something else", "succeeded"))
        store.rename("title", "Apple")
        store.append("body", Turn("Something else", "Apple", "succeeded"))
        store.rename("body", "Bananas")
        val all = store.list()
        val found = hits(store, "Apple", all)
        assertEquals("title", found.hits.first().id)
        assertTrue(found.hits.first().inTitle)
    }

    @Test fun newerWinsWhenScoresTie() {
        val store = ConversationStore(tmp.newFolder())
        store.append("old", Turn("Question", "They all mention grapes", "succeeded"))
        store.append("new", Turn("Question", "They all mention grapes", "succeeded"))
        val all = listOf(summary("old", "Question", updatedAt = 1L), summary("new", "Question", updatedAt = 2L))
        assertEquals(listOf("new", "old"), hits(store, "Grapes", all).hits.map { it.id })
    }

    @Test fun pinnedBreaksTies() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Question", "Apple", "succeeded"))
        store.append("b", Turn("Question", "Apple", "succeeded"))
        val plain = summary("a", "Question", updatedAt = 5L)
        val pinned = summary("b", "Question", updatedAt = 5L, pinnedAt = 7L)
        assertEquals(listOf("b", "a"), hits(store, "Apple", listOf(plain, pinned)).hits.map { it.id })
    }

    @Test fun snippetKeepsContextAndMarksTruncation() {
        val store = ConversationStore(tmp.newFolder())
        val text = "Start" + "Medium".repeat(200) + "Target word" + "Back".repeat(200)
        store.append("a", Turn("Question", text, "succeeded"))
        val snippet = hits(store, "Target word").hits.single().snippet.orEmpty()
        assertTrue(snippet.contains("Target word"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
    }

    @Test fun snippetDoesNotRepeatTheTitleWhenTitleIsTheFirstMessage() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Milk", "Okay", "succeeded"))
        store.rename("a", "Milk")
        assertNull(hits(store, "Milk").hits.single().snippet)
    }

    /** When the title is good or modified and different from the first sentence, the first sentence will still be displayed as a fragment. */
    @Test fun snippetShowsTheFirstMessageWhenTheTitleDiffersFromIt() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Help me plan the Kyoto route", "Okay", "succeeded"))
        store.setTitle("a", "Kyoto Travel")
        assertEquals("Help me plan the Kyoto route", hits(store, "Kyoto").hits.single().snippet)

        // The sidebar heading when the title is not taken up is the first line of the first sentence, and still does not repeat
        store.append("b", Turn("Get milk, \n, and eggs", "Okay", "succeeded"))
        val shown = store.list().map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        assertNull(hits(store, "Milk", shown).hits.single().snippet)
    }

    @Test fun snippetDoesNotSplitEmoji() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Question", "😀".repeat(60) + "Target word", "succeeded"))
        val snippet = hits(store, "Target word").hits.single().snippet.orEmpty()
        assertFalse(hasLoneSurrogate(snippet))
    }

    @Test fun draftWithoutFileMatchesTitleOnly() {
        val store = ConversationStore(tmp.newFolder())
        val draft = summary("draft", "It's not out of the draft yet", updatedAt = 0L)
        assertEquals(listOf("draft"), hits(store, "Draft", listOf(draft)).hits.map { it.id })
        assertEquals(emptyList<String>(), hits(store, "Text", listOf(draft)).hits.map { it.id })
    }

    @Test fun corruptFileDoesNotStopTitleSearch() {
        val dir = tmp.newFolder()
        File(dir, "a.json").writeText("{ not json")
        val store = ConversationStore(dir)
        val all = listOf(summary("a", "Bad conversation", updatedAt = 1L))
        assertEquals(listOf("a"), hits(store, "It's broken", all).hits.map { it.id })
        assertEquals(emptyList<String>(), hits(store, "Text", all).hits.map { it.id })
    }

    @Test fun cacheReReadsOnlyWhenUpdatedAtChanges() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Old problem", "Old answer", "succeeded"))
        val stale = summary("a", "Old problem", updatedAt = 1L)
        assertEquals(emptyList<String>(), hits(store, "New content", listOf(stale)).hits.map { it.id })

        store.append("a", Turn("New content", "New answer", "succeeded"))
        // Cache is used when time is not changed (Cache keys are updatedAt in the list, not the file itself)
        assertEquals(emptyList<String>(), hits(store, "New content", listOf(stale)).hits.map { it.id })
        val fresh = summary("a", "Old problem", updatedAt = 2L)
        assertEquals(listOf("a"), hits(store, "New content", listOf(fresh)).hits.map { it.id })
    }

    @Test fun clearDropsCachedBodies() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Old problem", "Old answer", "succeeded"))
        val stale = summary("a", "Old problem", updatedAt = 1L)
        assertEquals(emptyList<String>(), hits(store, "New content", listOf(stale)).hits.map { it.id })

        store.append("a", Turn("New content", "New answer", "succeeded"))
        assertEquals(emptyList<String>(), hits(store, "New content", listOf(stale)).hits.map { it.id })
        store.search.clear()
        assertEquals(listOf("a"), hits(store, "New content", listOf(stale)).hits.map { it.id })
    }

    @Test fun emptyQueryMatchesNothing() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Question", "Answer", "succeeded"))
        assertTrue(hits(store, "   ").hits.isEmpty())
        assertTrue(store.search.titleMatches("   ", store.list()).isEmpty())
    }

    @Test fun bodyHitsCarryTheMessageTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Tickets", "I've bought it", "succeeded", steers = listOf("Turn it into a window")))
        assertEquals(ChatTarget.Message(0, null), hits(store, "Tickets").hits.single().target)
        assertEquals(ChatTarget.Message(0, 0), hits(store, "- Against the window").hits.single().target)
        assertEquals(ChatTarget.Status(0), hits(store, "Buy it").hits.single().target)
    }

    @Test fun replyHitsCarryTheSteerReplyTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Tickets", "Completed", "succeeded", steers = listOf("Turn it into a window"), finishedReplies = listOf("I'm changing it")))
        store.append("b", Turn("Refunds", "Completed", "succeeded", steers = listOf("Forget it"), interruptedReplies = listOf("If you're interrupted,")))
        assertEquals(ChatTarget.Reply(0, 0, interrupted = false), hits(store, "I'm changing it").hits.single().target)
        assertEquals(ChatTarget.Reply(0, 0, interrupted = true), hits(store, "Interrupted").hits.single().target)
    }

    @Test fun targetPointsAtTheTurnThatMatched() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("First round", "Answer one", "succeeded"))
        store.append("a", Turn("Second round", "Answer two", "succeeded"))
        store.append("a", Turn("Round three", "Answer three", "succeeded"))
        assertEquals(ChatTarget.Message(2, null), hits(store, "Round three").hits.single().target)
        assertEquals(ChatTarget.Status(1), hits(store, "Answer two").hits.single().target)
    }

    @Test fun titleOnlyHitsHaveNoTarget() {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("It's not in the text", "Answer", "succeeded"))
        store.rename("a", "Apple")
        assertNull(hits(store, "Apple").hits.single().target)
        assertNull(store.search.titleMatches("Apple", store.list()).single().target)
    }

    private fun hasLoneSurrogate(s: String): Boolean = s.withIndex().any { (i, c) ->
        (c.isHighSurrogate() && (i + 1 >= s.length || !s[i + 1].isLowSurrogate())) ||
            (c.isLowSurrogate() && (i == 0 || !s[i - 1].isHighSurrogate()))
    }
}
