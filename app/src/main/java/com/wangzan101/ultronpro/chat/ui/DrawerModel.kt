package com.wangzan101.ultronpro.chat.ui


import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.i18n.trPlural

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.chat.ConversationHit
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.settings.Prerequisites
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as DateTextStyle
import java.time.temporal.TemporalAdjusters
import com.wangzan101.ultronpro.i18n.uiLocale

/** A conversation in the sidebar. [id] means null means the current conversation has not yet been saved to the conversation list. */
data class DrawerConversation(
    val id: String?,
    val title: String,
    val subtitle: String,
    val running: Boolean,
    val current: Boolean,
    val enabled: Boolean,
    /** The last time of the change (written to the right of the title); Items not yet saved to the conversation list are empty. */
    val time: String = "",
    /** Pinned: The small pin before the title, long-press the menu to "Unpin" button. */
    val pinned: Boolean = false,
    /** A conversation starting on a browser page to a page: the website (hostname), with a "Webpage" sub-tab after the title; Not null. */
    val site: String? = null,
    /** Branch from another conversation: a small branch icon before the title. */
    val branch: Boolean = false,
    /** Archived: The small box icon before the title, long-press the menu to select "Unarchive." */
    val archived: Boolean = false,
    /** Already saved to the conversation list (contains conversation files); Drafts that haven't spoken yet are false and cannot be archived. */
    val saved: Boolean = true,
    /** Archiving time; In the archive view, groups by file and counts as "archived days ago." */
    val archivedAt: Long? = null,
    /** The search results hit the main text: open the conversation and jump to this message; Only the title is null when hit. */
    val target: ChatTarget? = null,
    /** Affiliated project group ID; Null when unaffiliated. */
    val projectId: String? = null,
    /** The name of the belonging project group (used to directly indicate the ownership in the Archived, Searched, and In Progress lists). */
    val projectName: String? = null,
)

/** The result of a batch archive: a few were archived, some were archived because they were running a quest or the current conversation was untouched. */
data class ArchiveBatch(val archived: Int, val skipped: Int)

/** The one I just archived: the bottom gives a few seconds of 'Undo'. */
data class ArchiveUndo(val id: String, val title: String)

/** Time periods in the archive view: archived this week, earlier this month, and earlier. */
enum class ArchivePeriod { ThisWeek, ThisMonth, Earlier }

/** A group in the archive view. [rows] Maintain the incoming order (in reverse order of archive time). */
data class ArchiveGroup(val period: ArchivePeriod, val rows: List<DrawerConversation>)

/** A project group in the sidebar and its member dialogues. */
data class DrawerProjectGroup(val project: Project, val rows: List<DrawerConversation>)

/** Dialog sections in the sidebar: Ongoing, Project Group, Top, Recent. */
data class DrawerSections(
    val running: List<DrawerConversation>,
    val recent: List<DrawerConversation>,
    val pinned: List<DrawerConversation> = emptyList(),
    val projects: List<DrawerProjectGroup> = emptyList(),
)

/** Multi-select range follow list: search hits, independent archive lists, or regular sidebars. Unnumbered lines cannot be checked. */
fun drawerSelectableIds(
    sections: DrawerSections,
    archived: List<DrawerConversation>,
    archivedView: Boolean,
    search: DrawerSearch? = null,
): Set<String> {
    val rows = when {
        archivedView -> archived
        search != null -> search.hits
        else -> sections.running + sections.pinned + sections.recent + sections.projects.flatMap { it.rows }
    }
    return rows.mapNotNull { it.id }.toSet()
}

/** When mixing archived and unarchived hits, only delete operations applicable to all selected items are provided. */
internal fun DrawerSearch.selectedArchiveState(selected: Set<String>, filter: SearchArchiveFilter): Boolean? {
    val states = hits.filter { it.id in selected }.map { it.archived }.toSet()
    return if (states.isEmpty()) filter == SearchArchiveFilter.Archived else states.singleOrNull()
}

internal const val DRAWER_END_KEY = "end"

/** The top item in the normal sidebar list; When there is no content, only the end occupies the space. */
internal fun drawerNormalFirstKey(
    sections: DrawerSections,
    showProjectsSection: Boolean,
    hasArchiveEntry: Boolean = false,
): String = when {
    sections.running.isNotEmpty() -> "h-running"
    showProjectsSection -> "h-projects"
    sections.pinned.isNotEmpty() -> "h-pinned"
    sections.recent.isNotEmpty() -> "h-recent"
    hasArchiveEntry -> "archive-entry"
    else -> DRAWER_END_KEY
}

/**
 * Normal Whether to return to top when the top section key changes:
 * Do not force a rebound when entering or recovering from a state for the first time; When loading content from an empty list for the first time, you must return to the top to avoid pressing the last placeholder key to jump to the bottom;
 * Originally stopping at the top of the old first segment, when the new segment is inserted in front of it, it also reverts back to the top to reveal the new segment; if it has flipped downward, it remains in the current position.
 */
internal fun shouldResetDrawerScrollToTop(
    previousFirstKey: String?,
    currentFirstKey: String,
    firstVisibleKey: Any?,
    firstVisibleScrollOffset: Int,
): Boolean {
    if (previousFirstKey == null || previousFirstKey == currentFirstKey) return false
    if (previousFirstKey == DRAWER_END_KEY) return true
    return firstVisibleKey == previousFirstKey && firstVisibleScrollOffset == 0
}

/** Search candidates: deleted items are not searched on the spot; Then filter by archive status; search all archived items (result rows marked with archive marks). */
internal fun drawerSearchCandidates(
    all: List<ConversationSummary>,
    deleted: Set<String>,
    filter: SearchArchiveFilter,
): List<ConversationSummary> =
    all.asSequence()
        .filter { it.id !in deleted }
        .filter {
            when (filter) {
                SearchArchiveFilter.All -> true
                SearchArchiveFilter.Active -> it.archivedAt == null
                SearchArchiveFilter.Archived -> it.archivedAt != null
            }
        }
        .map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        .toList()

/** Search for the original hits you get; Before displaying, switch the current pin, run, and time buttons to the rows in the sidebar. */
internal data class SearchOutcome(
    val query: String,
    val hits: List<ConversationHit>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

/** Current conversation in the sidebar: whether there are any tasks running, title, subtitle (what they are doing). */
/**
 * For tasks sent out by the front desk under the [id] name in this chat, the line below the sidebar says: one item says what it is doing, several say "n items in progress"; Not null.
 * [byShown] See [[ChatViewModel.runningByShown],[[goal] Provides what a task dialogue is currently doing.
 */
fun deskWorkLine(id: String?, byShown: Map<String, List<String>>, goal: (String) -> String?): String? {
    val kids = id?.let(byShown::get)?.filter { it != id }.orEmpty()
    return when (kids.size) {
        0 -> null
        1 -> goal(kids[0])?.let(ChatCopy::plainTitle)?.ifBlank { null }
        else -> tr(R.string.desk_pill_many, kids.size)
    }
}

data class CurrentConversation(val id: String?, val running: Boolean, val title: String, val subtitle: String)

/**
 * "In Progress" refers to dialogues with ongoing tasks and dialogues where the first text has not yet been completed; "Pinned" refers to other pinned conversations, with the most recently pinned ones coming first;
 * "Recent" refers to the remaining conversations, with the most recent changes coming first. Each dialogue only appears in a segment: pinned dialogues have tasks listed as ongoing while running (with pins), and return to the pin after finishing.
 * Archived conversations are not pinned or recent, but are still listed as 'In Progress' while running quests; Even if the one you're currently looking at, keep it even if it's archived, so you can easily know where you are.
 */
fun drawerSections(
    all: List<ConversationSummary>,
    current: CurrentConversation,
    others: List<String>,
    otherTitle: (String) -> String?,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    projects: List<Project> = emptyList(),
    pendingReplyTitles: Map<String, String> = emptyMap(),
    otherSubtitle: (String) -> String? = { null },
): DrawerSections {
    val byId = all.associateBy { it.id }
    val projectNames = projects.associate { it.id to it.name }
    fun timeOf(id: String?) = byId[id]?.takeIf { it.updatedAt != 0L }?.let { conversationTime(it.updatedAt, now, zone) }.orEmpty()
    fun pinned(id: String?) = byId[id]?.pinnedAt != null
    fun archived(id: String?) = byId[id]?.archivedAt != null
    fun saved(id: String?) = byId[id]?.updatedAt?.let { it != 0L } ?: false
    fun projectOf(id: String?) = byId[id]?.projectId?.takeIf { it in projectNames }
    val unsavedReplies = pendingReplyTitles.filterKeys { !saved(it) }
    val currentReply = current.id?.let(unsavedReplies::get)
    val running = buildList {
        if (current.running || currentReply != null) {
            val pid = projectOf(current.id)
            val title = current.title.ifBlank { currentReply?.let(ChatCopy::plainTitle).orEmpty() }.ifBlank { tr(R.string.chat_new) }
            add(DrawerConversation(current.id, title, current.subtitle, true, true, true, time = timeOf(current.id), pinned = pinned(current.id), site = byId[current.id]?.page?.host, branch = byId[current.id]?.branchOf != null, archived = archived(current.id), saved = saved(current.id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
        (others + unsavedReplies.keys).filter { it != current.id }.distinct().forEach { id ->
            val title = (unsavedReplies[id] ?: byId[id]?.title ?: otherTitle(id))?.let(ChatCopy::plainTitle)?.ifBlank { null } ?: tr(R.string.drawer_running_task)
            val pid = projectOf(id)
            add(DrawerConversation(id, title, otherSubtitle(id) ?: tr(R.string.drawer_running), running = true, current = false, enabled = true, time = timeOf(id), pinned = pinned(id), site = byId[id]?.page?.host, branch = byId[id]?.branchOf != null, archived = archived(id), saved = saved(id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
    }
    val runningIds = running.mapNotNull { it.id }.toSet()
    fun entry(s: ConversationSummary): DrawerConversation =
        drawerEntry(s, current.id, running = s.id in runningIds, time = timeOf(s.id), subtitle = originLabel(s.origin).orEmpty(),
            projectName = s.projectId?.let(projectNames::get))
    // Archived conversations are not in the main list; The exception you're currently watching is the one; otherwise, after opening the archived conversation, you wouldn't know where you are
    val rest = all.filter { it.id !in runningIds && (it.archivedAt == null || it.id == current.id) }
    val grouped = rest.filter { it.projectId != null && it.projectId in projectNames }.groupBy { it.projectId!! }
    val projectGroups = projects.map { project ->
        val rows = grouped[project.id].orEmpty()
            .sortedWith(compareByDescending<ConversationSummary> { it.pinnedAt != null }.thenByDescending { it.pinnedAt ?: 0L }.thenByDescending { it.updatedAt })
            .map(::entry)
        DrawerProjectGroup(project, rows)
    }
    val standalone = rest.filter { it.projectId == null || it.projectId !in projectNames }
    val pinnedRows = standalone.filter { it.pinnedAt != null }.sortedByDescending { it.pinnedAt }.map(::entry)
    val recent = standalone.asSequence().filter { it.pinnedAt == null }.take(MAX_RECENT).map(::entry).toList()
    return DrawerSections(running, recent, pinnedRows, projectGroups)
}

/** A conversation in the sidebar looks like: the sidebar list and search results are shared to avoid two rules getting confused. */
/** The words where the dialogue came from ("via Claude," "handed over by the computer"); In ULTRON-PRO, the one opened is null. */
internal fun originLabel(origin: ConversationSummary.Origin?): String? = when (origin) {
    is ConversationSummary.Origin.Via -> tr(R.string.chat_source_via, origin.name)
    ConversationSummary.Origin.Computer -> tr(R.string.chat_source_mcp)
    null -> null
}

internal fun drawerEntry(
    s: ConversationSummary,
    currentId: String?,
    running: Boolean,
    time: String,
    subtitle: String = "",
    target: ChatTarget? = null,
    projectName: String? = null,
): DrawerConversation {
    val isCurrent = s.id == currentId
    return DrawerConversation(
        s.id, ChatCopy.plainTitle(s.title), subtitle, running, isCurrent, true, time,
        pinned = s.pinnedAt != null, site = s.page?.host, branch = s.branchOf != null,
        archived = s.archivedAt != null, saved = s.updatedAt != 0L, archivedAt = s.archivedAt, target = target,
        projectId = s.projectId, projectName = projectName,
    )
}

/** Conversation time: write the time today, yesterday "yesterday," the day of the week within the week, the month and day this year, and even earlier, add the year. */
fun conversationTime(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = t.toLocalDate()
    val days = today.toEpochDay() - day.toEpochDay()
    return when {
        days <= 0L -> "%d:%02d".format(t.hour, t.minute)
        days == 1L -> tr(R.string.drawer_yesterday)
        days < 7L -> t.dayOfWeek.getDisplayName(DateTextStyle.SHORT, uiLocale())
        day.year == today.year -> tr(R.string.date_month_day, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
        else -> tr(R.string.date_year_month_day, day.year, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
    }
}

/** Which sections are archived from: this week (counted from Monday), earlier this month, or earlier. */
fun archivePeriod(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): ArchivePeriod {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return when {
        !day.isBefore(weekStart) -> ArchivePeriod.ThisWeek
        day.year == today.year && day.month == today.month -> ArchivePeriod.ThisMonth
        else -> ArchivePeriod.Earlier
    }
}

/** Archive views are grouped by time period; If you don't record the archive time, you can go to 'Earlier' and won't miss anything. Empty group does not appear. */
fun archiveGroups(
    rows: List<DrawerConversation>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ArchiveGroup> =
    ArchivePeriod.values().mapNotNull { period ->
        val group = rows.filter {
            (it.archivedAt?.let { at -> archivePeriod(at, now, zone) } ?: ArchivePeriod.Earlier) == period
        }
        if (group.isEmpty()) null else ArchiveGroup(period, group)
    }

/** Group titles: This Week / This Month / Earlier. */
fun archivePeriodLabel(period: ArchivePeriod): String = tr(
    when (period) {
        ArchivePeriod.ThisWeek -> R.string.drawer_archive_this_week
        ArchivePeriod.ThisMonth -> R.string.drawer_archive_this_month
        ArchivePeriod.Earlier -> R.string.drawer_archive_earlier
    }
)

/** "Archived 3 days ago"; Those who file on the day say "Archive today." */
fun archivedAgo(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = (today.toEpochDay() - day.toEpochDay()).coerceAtLeast(0L).toInt()
    return if (days == 0) tr(R.string.drawer_archived_today)
    else trPlural(R.plurals.drawer_archived_days_ago, days, days)
}

/** The status of the line below the ULTRON-PRO name at the top of the sidebar shows whether it is good (green dot) or needs to be handled (orange dot). */
fun readiness(check: Prerequisites.Check): Pair<String, Boolean> = when {
    !check.canStartTask -> tr(R.string.chat_cannot_start) to false
    !check.phoneReady -> tr(R.string.drawer_phone_not_ready) to false
    else -> tr(R.string.all_ready) to true
}

private const val MAX_RECENT = 50
