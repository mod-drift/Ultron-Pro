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

/** A conversation in the sidebar. [id] is null, which means the current conversation has not been saved in the conversation list. */
data class DrawerConversation(
    val id: String?,
    val title: String,
    val subtitle: String,
    val running: Boolean,
    val current: Boolean,
    val enabled: Boolean,
    /** The time of the last change (written to the right of the title); if it has not been saved in the conversation list, it will be empty. */
    val time: String = "",
    /** Top: The little nail in the front title, the long-click menu is "Untop." */
    val pinned: Boolean = false,
    /** The dialogue started on the browser page with a page: the website (host name), a small "page" label behind the title; not for null. */
    val site: String? = null,
    /** Branched from another conversation: a small branch icon before the title. */
    val branch: Boolean = false,
    /** Archived: The previous small box icon with the long press menu is "Unfiled". */
    val archived: Boolean = false,
    /** Already saved in the conversation list (with conversation files); drafts that have not yet been spoken are false and cannot be archived. */
    val saved: Boolean = true,
    /** Time for archiving; grouping it in the archive view, counting "archived a few days ago". */
    val archivedAt: Long? = null,
    /** The search result hits the text: jump to this message after opening the conversation; it is null when only the title is hit. */
    val target: ChatTarget? = null,
    /** The id of the project group it belongs to; it is null when it does not belong to a project. */
    val projectId: String? = null,
    /** The name of the project group to which it belongs (used to directly indicate ownership in the archived, search and ongoing lists). */
    val projectName: String? = null,
)

/** Result of batch archiving: several archived, several because they were running tasks or the current conversation was not active. */
data class ArchiveBatch(val archived: Int, val skipped: Int)

/** The one that was just filed: "Undo" at the bottom for a few seconds. */
data class ArchiveUndo(val id: String, val title: String)

/** The time period in the archive view: archived this week, earlier this month, and earlier. */
enum class ArchivePeriod { ThisWeek, ThisMonth, Earlier }

/** A group in the archive view. [rows] Keep the order passed in (in reverse order of archive time). */
data class ArchiveGroup(val period: ArchivePeriod, val rows: List<DrawerConversation>)

/** A project group and its member conversations in the sidebar. */
data class DrawerProjectGroup(val project: Project, val rows: List<DrawerConversation>)

/** Conversation segments in the sidebar: ongoing, project grouping, pinned, and recent. */
data class DrawerSections(
    val running: List<DrawerConversation>,
    val recent: List<DrawerConversation>,
    val pinned: List<DrawerConversation> = emptyList(),
    val projects: List<DrawerProjectGroup> = emptyList(),
)

/** Multiple selection range following list: search hits, independent archive list, or normal sidebar. Unnumbered rows cannot be checked. */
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

/** When selecting a mix of archived and unarchived hits, only provide a delete action that applies to all selections. */
internal fun DrawerSearch.selectedArchiveState(selected: Set<String>, filter: SearchArchiveFilter): Boolean? {
    val states = hits.filter { it.id in selected }.map { it.archived }.toSet()
    return if (states.isEmpty()) filter == SearchArchiveFilter.Archived else states.singleOrNull()
}

internal const val DRAWER_END_KEY = "end"

/** The key of the top item in the ordinary sidebar list; when there is no content, only the end placeholder is left. */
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
 * Whether to return to the top when the key of the top section of the ordinary list changes:
 * Do not force back to the top when entering or recovering from the state for the first time; you must go back to the top when loading content from an empty list for the first time, and avoid pressing the end placeholder key to jump to the bottom;
 * It originally stopped at the top of the old first item and when the new paragraph is inserted in front of it, it also moves back to expose the new paragraph. If it has been turned down, it maintains the current position.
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

/** Search candidates: deleted ones are not searched on the spot; filter by archive status, and archived ones are also searched when they are all (result rows are marked with archive marks). */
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

/** Search for the original hit; before displaying, click the top, run, and time at this moment to change to the row in the side column. */
internal data class SearchOutcome(
    val query: String,
    val hits: List<ConversationHit>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

/** How the current conversation looks in the sidebar: whether there are tasks running, title, subtitle (what is being done). */
/**
 * The front desk sent a run for this chat [id], the line below the sidebar: one says what it is doing, several says "n is working" ; none is for null.
 * [byShown] See [ChatViewModel.runningByShown], [goal] gives what a task dialog is doing.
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
 * The "work in progress" is the running conversation and the first one that has not yet been set; the "top" is the rest of the top dialogue, which has recently been ahead of it;
 * "Recently" is the rest of the conversation, which has recently been changed. Each conversation only occurs in one period: the top dialogue is tasked to run in the middle (with nails) and then to go back to the top.
 * Archived conversations are not included in the pinned and recent ones, but they are still listed as in progress when running tasks; the one you are currently watching will be kept even if it is archived, so you can easily know where you are.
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
    // The archived conversation is not in the main list; the exception is currently being looked at, otherwise you don't know where you are when you open the archive conversation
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

/** What a conversation looks like in the sidebar: The sidebar list and search results are shared to prevent the two rules from diverging. */
/** The words from which the conversation came ( "by the computer" by Claude" ); the text in ULTRON-PRO is null. */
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

/** Time for dialogue: Today, yesterday, "Yesterday", a few days a week, a few days this year, and earlier. */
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

/** In which period the archiving time falls: this week (counting from Monday), earlier this month, or earlier. */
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

/** Archive views are grouped by time periods; the unarchived return to " earlier " does not occur. Empty groups do not appear. */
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

/** Group title: this week / this month / earlier. */
fun archivePeriodLabel(period: ArchivePeriod): String = tr(
    when (period) {
        ArchivePeriod.ThisWeek -> R.string.drawer_archive_this_week
        ArchivePeriod.ThisMonth -> R.string.drawer_archive_this_month
        ArchivePeriod.Earlier -> R.string.drawer_archive_earlier
    }
)

/** "Archived in 3 day before"; the day in the archive said "Today's Archive". */
fun archivedAgo(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = (today.toEpochDay() - day.toEpochDay()).coerceAtLeast(0L).toInt()
    return if (days == 0) tr(R.string.drawer_archived_today)
    else trPlural(R.plurals.drawer_archived_days_ago, days, days)
}

/** The status line below the ULTRON-PRO name at the top of the sidebar, and whether it is good (green dot) or needs processing (orange dot). */
fun readiness(check: Prerequisites.Check): Pair<String, Boolean> = when {
    !check.canStartTask -> tr(R.string.chat_cannot_start) to false
    !check.phoneReady -> tr(R.string.drawer_phone_not_ready) to false
    else -> tr(R.string.all_ready) to true
}

private const val MAX_RECENT = 50
