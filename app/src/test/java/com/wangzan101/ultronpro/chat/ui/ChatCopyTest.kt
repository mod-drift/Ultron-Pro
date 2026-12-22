package com.wangzan101.ultronpro.chat.ui

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.chat.BranchOrigin
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.core.model.usage.TaskCost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import com.wangzan101.ultronpro.settings.ui.SandboxCopy
import com.wangzan101.ultronpro.settings.ui.models.Page

class ChatCopyTest {
    @get:Rule val texts = ChineseTexts()

    /** The recommended tasks are only initialized with the alarm clock and schedule; the promotion items are written down in the top card and do not enter the recommended tasks. */
    @Test fun recommendationSeedsAreAlarmsAndSchedule() {
        assertEquals(listOf(ChatCopy.ExampleKind.Alarm, ChatCopy.ExampleKind.Schedule), ChatCopy.examples.map { it.kind })
        assertEquals(ChatCopy.examples.map { it.title to it.prompt }, ChatCopy.recommendationSeeds())
    }

    /** Promotion of empty dialogue: three items, the first one is GitHub star, each item has a title and prompt word. */
    @Test fun promosStartWithGithubStar() {
        val promos = ChatCopy.promos
        assertEquals(3, promos.size)
        assertEquals(ChatCopy.ExampleKind.Web, promos.first().kind)
        assertTrue(promos.first().prompt.contains("https://github.com/mod-drift/Ultron-Pro"))
        promos.forEach { assertTrue(it.title.isNotBlank() && it.prompt.isNotBlank()) }
    }

    @Test fun taskCostShowsTwoDecimalPlaces() {
        assertEquals("1.20", ChatTokensCopy.cost(TaskCost("1.2", "1.2")))
        assertEquals("0.00", ChatTokensCopy.cost(TaskCost("0.001", "0.004")))
        assertEquals("¥0.01 –0.02", ChatTokensCopy.cost(TaskCost("0.005", "0.015")))
    }

    /** Branch title: Add a suffix after the source title, and the total length should not exceed 24 words; the source title is cut off, the suffix is retained, and the emoji is not cut into half. */
    @Test fun branchTitleKeepsTheSuffixWhenTruncating() {
        val suffix = " • Branches"
        val long = "One, two, three, four, five, seven, eight, nine, two, four, five, six, seven, eight, nine, nine, three, four, five"
        val title = ChatCopy.branchTitle(long, suffix)
        assertTrue(title.endsWith(suffix))
        assertEquals(24, title.length)
        assertEquals("Short title $suffix", ChatCopy.branchTitle("Short Title", suffix))
        val emoji = ChatCopy.branchTitle("😀".repeat(21), suffix)
        assertTrue(emoji.endsWith(suffix))
        assertFalse(emoji.dropLast(suffix.length).lastOrNull()?.isHighSurrogate() ?: false)
    }

    @Test fun titleIsTheFirstLineOfTheFirstMessage() {
        val first = Exchange("Car search \n attachment: /workspace/inbox/a.pdf (1 KB)", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("Car number", ChatCopy.title(listOf(first, first.copy(goal = "Check again"))))
        assertEquals("", ChatCopy.title(emptyList()))
        // Only attachments: not heading the path
        assertEquals("Photos", ChatCopy.title(listOf(first.copy(goal = "Annex: /workspace/inbox/a.jpg (1 KB)"))))
        assertEquals("a.pdf", ChatCopy.plainTitle("Annex: /workspace/inbox/a.pdf (1 KB)"))
        assertEquals(ScreenCopy.TAG, ChatCopy.plainTitle("[[screen:s1]]"))
        // On the browser page, ask one page: Page not a proper title
        val paged = com.wangzan101.ultronpro.core.agent.AttachedPage.compose(com.wangzan101.ultronpro.core.agent.AttachedPage.Page("https://a.example/", "Page"), "Pick a \n in the second line")
        assertEquals("Pick one", ChatCopy.plainTitle(paged))
        // Small application page-specified activities: the values entered in the page are original, the sentence where the invisible mark is not included in the title, list
        val asked = "Cha " + com.wangzan101.ultronpro.core.miniapp.PageValues.mark("Milk") + " Price"
        assertEquals("Check the price of milk", ChatCopy.plainTitle(asked))
        assertEquals("Check the price of milk", ScreenCopy.plain(asked))
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test fun drawerListsRunningThenRecent() {
        val now = at(2026, 10, 27, 15)
        val all = listOf(
            ConversationSummary("a", "Near the river", at(2026, 10, 27, 14)),
            ConversationSummary("b", "Tomorrow's big ticket", at(2026, 10, 26)),
            ConversationSummary("c", "PDF Pointing", at(2026, 10, 26)),
        )
        val current = CurrentConversation("a", running = true, title = "Near the river", subtitle = "Operating takeout")
        val s = drawerSections(
            all, current, others = listOf("c", "d"), otherTitle = { if (it == "d") "Second assignment" else null },
            now = now, zone = zone,
        )
        assertEquals(listOf("a", "c", "d"), s.running.map { it.id })
        assertEquals(listOf("Near the river", "PDF Pointing", "Second assignment"), s.running.map { it.title })
        assertEquals("Operating takeout", s.running.first().subtitle)
        assertTrue(s.running.first().current)
        assertEquals(listOf("b"), s.recent.map { it.id })
        assertEquals("", s.recent.single().subtitle)
    }

    /** The top-up conversation is in the "top" section, the most recent one is in front of it, not in the "latest"; the task is only in progress (with nails). */
    @Test fun drawerListsPinnedAboveRecent() {
        val all = listOf(
            ConversationSummary("a", "One", 40L),
            ConversationSummary("b", "Two", 30L, pinnedAt = 100L),
            ConversationSummary("c", "III", 20L),
            ConversationSummary("d", "Four", 10L, pinnedAt = 200L),
            ConversationSummary("e", "Five", 5L, pinnedAt = 300L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "One", ""), others = listOf("e"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("e"), s.running.map { it.id })
        assertTrue(s.running.single().pinned)
        assertEquals(listOf("d", "b"), s.pinned.map { it.id })
        assertTrue(s.pinned.all { it.pinned })
        assertEquals(listOf("a", "c"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.pinned })
        // Untop: return to the "recent" line by change time
        val unpinned = drawerSections(all.map { if (it.id == "b") it.copy(pinnedAt = null) else it }, CurrentConversation("a", false, "One", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("e", "d"), unpinned.pinned.map { it.id })
        assertEquals(listOf("a", "b", "c"), unpinned.recent.map { it.id })
    }

    /** The dialogue started on the browser page with a page: the sidebar with a website (with a small "page" label and a website name) is in progress and in the last two paragraphs. */
    @Test fun drawerMarksConversationsStartedFromAPage() {
        val page = com.wangzan101.ultronpro.chat.PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "Search")
        val all = listOf(ConversationSummary("a", "One", 0L, page = page), ConversationSummary("b", "Two", 0L), ConversationSummary("c", "III", 0L, page = page))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), others = listOf("c"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("shop.example.com", null), s.recent.map { it.site })
        assertEquals("shop.example.com", s.running.single().site)
    }

    /** Branched conversations have a branch mark in the sidebar; ordinary conversations do not. */
    @Test fun drawerMarksBranchedConversations() {
        val origin = BranchOrigin("parent", 1, afterTurn = true, at = 5L)
        val all = listOf(ConversationSummary("a", "One", 0L, branchOf = origin), ConversationSummary("b", "Two", 0L))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf(true, false), s.recent.map { it.branch })
    }

    /** When the current conversation has not been saved in the list (the first sentence has just been sent), it is also listed as in progress and can be clicked. */
    @Test fun drawerListsUnsavedCurrentConversationAsRunning() {
        val fresh = drawerSections(emptyList(), CurrentConversation(null, true, "", "Processing"), emptyList(), { null }, 0L, zone)
        assertEquals("New Dialogue", fresh.running.single().title)
        assertTrue(fresh.running.single().enabled)
    }

    /** Archived conversations are not included in the pinned and recent ones; the one you are currently viewing is retained (with an archive mark), and those that are still running tasks are still listed as in progress. */
    @Test fun drawerHidesArchivedExceptCurrentAndRunning() {
        val all = listOf(
            ConversationSummary("a", "One", 30L),
            ConversationSummary("b", "Two", 20L, archivedAt = 5L),
            ConversationSummary("c", "III", 10L, archivedAt = 6L),
            ConversationSummary("d", "Four", 5L, archivedAt = 7L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "One", ""), others = listOf("d"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("d"), s.running.map { it.id })
        assertTrue(s.running.single().archived)
        assertEquals(listOf("a"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.archived })
        // The one that's in the file: keep it or don't know where you are
        val cur = drawerSections(all, CurrentConversation("b", false, "Two", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf("a", "b"), cur.recent.map { it.id })
        assertTrue(cur.recent.last().archived)
        assertTrue(cur.recent.last().current)
        // There's a lot of them without filing
        val plain = drawerSections(all.map { it.copy(archivedAt = null) }, CurrentConversation("a", false, "One", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("a", "b", "c", "d"), plain.recent.map { it.id })
    }

    /** The check range of multi-select follows the view: the normal side column is the listed conversations, and the archive view is the archived ones; the draft is not numbered and cannot be checked. */
    @Test fun drawerSelectableIdsFollowTheView() {
        val sections = DrawerSections(
            running = listOf(DrawerConversation("a", "One", "", running = true, current = true, enabled = true)),
            recent = listOf(
                DrawerConversation("b", "Two", "", running = false, current = false, enabled = true),
                DrawerConversation(null, "New Dialogue", "", running = false, current = false, enabled = true),
            ),
        )
        val archived = listOf(DrawerConversation("c", "III", "", running = false, current = false, enabled = true, archived = true))
        assertEquals(setOf("a", "b"), drawerSelectableIds(sections, archived, archivedView = false))
        assertEquals(setOf("c"), drawerSelectableIds(sections, archived, archivedView = true))
    }

    @Test fun searchSelectionUsesOnlyHitsAndOffersTheMatchingArchiveAction() {
        val current = CurrentConversation("recent-1", false, "Current Dialogue", "")
        val recent = (1..51).map { ConversationSummary("recent-$it", "History $it", 100L - it) }
        val archived = ConversationSummary("archived", "Old Archive", 1L, archivedAt = 2L)
        val sections = drawerSections(recent + archived, current, emptyList(), { null }, now = 100L)
        val archivedRow = drawerEntry(archived, current.id, running = false, time = "")
        val oldest = drawerEntry(recent.last(), current.id, running = false, time = "")
        val results = DrawerSearch(listOf(archivedRow, oldest), searching = false)

        val normalIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false)
        assertTrue(current.id in normalIds)
        assertFalse(archived.id in normalIds)
        assertFalse(recent.last().id in normalIds)
        assertEquals(setOf(archived.id), drawerSelectableIds(sections, listOf(archivedRow), archivedView = true))
        val searchIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false, search = results)
        assertEquals(setOf(archived.id, recent.last().id), searchIds)
        assertEquals(true, results.selectedArchiveState(setOf(archived.id), SearchArchiveFilter.All))
        assertEquals(false, results.selectedArchiveState(setOf(recent.last().id), SearchArchiveFilter.All))
        assertNull(results.selectedArchiveState(searchIds, SearchArchiveFilter.All))
        assertTrue(drawerSelectableIds(sections, listOf(archivedRow), false, results.copy(hits = emptyList())).isEmpty())
    }

    /** Search and filter: all including archives, unarchived/archived one side each; deleted ones will not be searched. */
    @Test fun drawerSearchCandidatesFilterByArchiveState() {
        val all = listOf(
            ConversationSummary("a", "Annex: /workspace/inbox/a.pdf (1 KB)", 3L),
            ConversationSummary("b", "Two", 2L, archivedAt = 1L),
            ConversationSummary("c", "III", 1L),
        )
        val deleted = setOf("c")
        assertEquals(listOf("a", "b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).map { it.id })
        assertEquals(listOf("a"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Active).map { it.id })
        assertEquals(listOf("b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Archived).map { it.id })
        // Title or the way it appears in the sidebar (delegate attachment rows)
        assertEquals("a.pdf", drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).first().title)
    }

    private fun archivedRow(id: String, archivedAt: Long) =
        DrawerConversation(id, id, "", running = false, current = false, enabled = true, archived = true, archivedAt = archivedAt)

    /** The archive view is segmented by archive time: this week (counting from Monday), this month, and earlier; if the archive time is not recorded, it will be archived earlier and will not be missed. */
    @Test fun archiveViewGroupsByWeekMonthAndOlder() {
        val now = at(2026, 11, 12, 15) // Thursday
        val rows = listOf(
            archivedRow("a", at(2026, 11, 12, 9)),
            archivedRow("b", at(2026, 11, 9, 20)),
            archivedRow("c", at(2026, 11, 2)),
            archivedRow("d", at(2026, 9, 30)),
        )
        val groups = archiveGroups(rows, now, zone)
        assertEquals(listOf(ArchivePeriod.ThisWeek, ArchivePeriod.ThisMonth, ArchivePeriod.Earlier), groups.map { it.period })
        assertEquals(listOf("a", "b"), groups[0].rows.map { it.id })
        assertEquals(listOf("c"), groups[1].rows.map { it.id })
        assertEquals(listOf("d"), groups[2].rows.map { it.id })
        val unknown = archiveGroups(
            listOf(DrawerConversation("e", "Five", "", running = false, current = false, enabled = true, archived = true)),
            now, zone,
        )
        assertEquals(listOf(ArchivePeriod.Earlier), unknown.map { it.period })
    }

    /** How long has it been in the archives for a line of writing: "Today's Archive" and "N Days ago" for the rest? */
    @Test fun archivedAgoSaysTodayOrDays() {
        val now = at(2026, 11, 12, 15)
        assertEquals("Today's archive", archivedAgo(at(2026, 11, 12, 9), now, zone))
        assertEquals("Archived on 3 day before", archivedAgo(at(2026, 11, 9, 15), now, zone))
        assertEquals("Archived on 40 day before", archivedAgo(at(2026, 10, 3, 15), now, zone))
        assertEquals("This week", archivePeriodLabel(ArchivePeriod.ThisWeek))
        assertEquals("This month", archivePeriodLabel(ArchivePeriod.ThisMonth))
        assertEquals("Even earlier", archivePeriodLabel(ArchivePeriod.Earlier))
    }

    @Test fun greetingFollowsTheTimeOfDay() {
        assertEquals("Good morning", ChatCopy.greeting(7))
        assertEquals("Good afternoon", ChatCopy.greeting(12))
        assertEquals("Good afternoon", ChatCopy.greeting(15))
        assertEquals("Good evening", ChatCopy.greeting(20))
        assertEquals("It's late", ChatCopy.greeting(2))
        assertEquals("It's late", ChatCopy.greeting(23))
        // one wording: every turn shows it
        assertEquals("It's late", ChatCopy.greeting(23, turn = -7))
    }

    @Test fun greetingVariantsRotateByTurn() {
        assertEquals("A", ChatCopy.greetingVariant("A|B", 0))
        assertEquals("B", ChatCopy.greetingVariant("A|B", 1))
        assertEquals("A", ChatCopy.greetingVariant("A|B", 2))
        assertEquals("B", ChatCopy.greetingVariant("A|B", -1))
        assertEquals("A", ChatCopy.greetingVariant("A", 3))
        assertEquals("B", ChatCopy.greetingVariant("|B|", 0))
        assertEquals("", ChatCopy.greetingVariant("", 0))
    }

    @Test fun clockLabel() {
        assertEquals("0:00", ChatCopy.clock(0))
        assertEquals("0:24", ChatCopy.clock(24_900))
        assertEquals("12:05", ChatCopy.clock(725_000))
        assertEquals("1:02:03", ChatCopy.clock(3_723_000))
        assertEquals("0:00", ChatCopy.clock(-5))
    }

    @Test fun subtitleSaysWhatIsGoingOn() {
        val working = Exchange("x", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("Processing" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, null))
        assertEquals("Operating Settings" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, "Settings"))
        assertEquals("Wait for you to take care of it" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.NeedsInput("?", null)), null))
        assertEquals("Wait for you to take care of it" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.Paused("why")), null))
        assertEquals("Wait till you unlock your phone" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.WaitingUnlock), null))
        assertNull(ChatCopy.subtitle(working.copy(status = ExchangeStatus.Done("Okay", null)), "Settings"))
        assertNull(ChatCopy.subtitle(null, null))
    }


    @Test fun placeholderFollowsTheComposer() {
        assertEquals(ChatCopy.EMPTY_PROMPT, ChatCopy.placeholder(ComposerMode.Idle, hasHistory = false))
        assertEquals("Keep saying something..", ChatCopy.placeholder(ComposerMode.Idle, hasHistory = true))
        assertEquals("Answer the question of ULTRON-PRO", ChatCopy.placeholder(ComposerMode.Answer, hasHistory = true))
        assertEquals("Supplementary or modified..", ChatCopy.placeholder(ComposerMode.Busy, hasHistory = true))
    }

    @Test fun drawerSectionsGroupsProjectChatsAndIncludesThemInSelectableIds() {
        val p1 = com.wangzan101.ultronpro.chat.Project(id = "p1", name = "Scientific research")
        val p2 = com.wangzan101.ultronpro.chat.Project(id = "p2", name = "Empty items")
        val all = listOf(
            ConversationSummary("c-p1-recent", "General members", 10L, projectId = p1.id),
            ConversationSummary("c-p1-pinned", "Top member", 5L, pinnedAt = 99L, projectId = p1.id),
            ConversationSummary("c-solo", "Independent dialogue", 20L),
            ConversationSummary("c-orphan", "Deleting dialogue", 15L, projectId = "missing"),
        )
        val s = drawerSections(
            all,
            CurrentConversation(null, false, "", ""),
            emptyList(),
            { null },
            now = 0L,
            zone = zone,
            projects = listOf(p1, p2),
        )
        assertEquals(2, s.projects.size)
        assertEquals(listOf("c-p1-pinned", "c-p1-recent"), s.projects[0].rows.map { it.id })
        assertEquals(listOf("Scientific research", "Scientific research"), s.projects[0].rows.map { it.projectName })
        assertEquals(emptyList<String>(), s.projects[1].rows.map { it.id })
        assertEquals(listOf("c-solo", "c-orphan"), s.recent.map { it.id })
        assertEquals(setOf("c-p1-pinned", "c-p1-recent", "c-solo", "c-orphan"), drawerSelectableIds(s, emptyList(), archivedView = false))
    }

    @Test fun sandboxCopyMarksProjectWorkspacesDistinctly() {
        val projectWs = com.wangzan101.ultronpro.cap.sandbox.WorkspaceUsage(
            dirName = "p-proj1", conversationId = null, title = "ULTRON-PRO development", bytes = 1024L, busy = false, projectId = "proj1",
        )
        val chatWs = com.wangzan101.ultronpro.cap.sandbox.WorkspaceUsage(
            dirName = "c-chat1", conversationId = "chat1", title = "- No, no, no", bytes = 512L, busy = false, projectId = null,
        )
        assertEquals("Project ULTRON-PRO development", SandboxCopy.workspaceTitle(projectWs))
        assertEquals("- No, no, no", SandboxCopy.workspaceTitle(chatWs))
    }
}
