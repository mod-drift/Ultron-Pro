package com.wangzan101.ultronpro.chat.ui


import androidx.compose.foundation.layout.Spacer
import com.wangzan101.ultronpro.ui.components.SquircleShape
import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.chat.Project
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.chat.ConversationSearch
import com.wangzan101.ultronpro.settings.Prerequisites
import androidx.compose.ui.geometry.Rect
import com.wangzan101.ultronpro.ui.components.UltronProLogo
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.WordmarkWeight

/**
 * Sidebar: slides out from the start side along with the chat card. The top left side is the logo, the right side is the settings (issues to be addressed or new versions have a small red dot);
 * Below is the feature list (long-press and drag to sort; the "More" line is the dividing line), then below are Ongoing, Projects, Pinned Conversations, and Recent Conversations;
 * At the bottom hang two panes of glass: a search box and a new dialogue, scrolling beneath them. Click the search box to enter Search: Collapse feature list, only list results, and move the search bar up with the keyboard.
 * Open and close the drawer pipe from the outside; only the contents are displayed here, and whatever you click is left to the callback.
 */
@Composable
fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** Words in the search box; When not idle, the sidebar enters search results, and the entry area gives way to the results. */
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    /** The result of the current query; Before finishing the search, [DrawerSearch.searching] is true. */
    search: DrawerSearch? = null,
    /** If there is a search index, the search box will appear; No dialogue is always displayed. */
    canSearch: Boolean = false,
    /** Archive filter for search results: All / View only unarchived / View only archived. */
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    /** What do you click on each function in the function list? */
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    /** Let AI use ULTRON-PRO, Message Channels: and the same page as the settings page. */
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    /** New version: On the left side of Settings, click the "Update" button to open the new version description. */
    onUpdate: (() -> Unit)? = null,
    /** Long press a saved dialogue: pop up the action menu (pin, rename, delete) in its original place; Bring the position and size of that line in the window. */
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    /** Multi-selection mode: A checkbox appears on the left side of each row; clicking a row means checking; Change the bottom to "N selected / Select all / Delete." */
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** Batch unarchive. */
    onUnarchiveSelected: () -> Unit = {},
    /** Batch archiving. */
    onArchiveSelected: () -> Unit = {},
    /** Progress and results of batch deletions; At the bottom, it is displayed; after deletion, it is cleared outside within seconds. */
    deleteBatch: DeleteBatch? = null,
    /** Results of batch archiving; Displayed at the bottom, it clears from the outside after a few seconds. */
    archiveBatch: ArchiveBatch? = null,
    /** The one just archived; The bottom shows "Undo," and after a few seconds, it will be cleared from the outside. */
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    /** Conversations listed in the archive view; Reverse order by archive time. */
    archived: List<DrawerConversation> = emptyList(),
    /** Viewing archive view: Lists replaced with archive dialogs, search box and navigation entry collapsed. */
    archivedView: Boolean = false,
    onOpenArchive: () -> Unit = {},
    onExitArchive: () -> Unit = {},
    showProjectsSection: Boolean = false,
    collapsedProjects: Set<String> = emptySet(),
    onToggleProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    onNewInProject: (String) -> Unit = {},
    onProjectActions: (Project, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    containerColor: Color = UltronProTheme.colors.bg,
    permanent: Boolean = false,
    open: Boolean = true,
    onShowScreen: (() -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    val searchActive = canSearch && !archivedView && query.isNotBlank()
    val searchResults = search.takeIf { searchActive }
    val selectableIds = remember(sections, archived, archivedView, searchResults) {
        drawerSelectableIds(sections, archived, archivedView, searchResults)
    }
    val selectedCount = selected.count { it in selectableIds }
    val allSelected = selectableIds.isNotEmpty() && selectedCount == selectableIds.size
    // Clicking into the search box opens the search: Function list collapsed, bottom bar changed to light gray search box plus "Cancel"; When there are text, the list is replaced with results (when entering multiple selections from search, the results are retained)
    var searchFocused by remember { mutableStateOf(false) }
    val searchMode = canSearch && !selecting && !archivedView && (searchFocused || query.isNotBlank())
    val focusManager = LocalFocusManager.current
    val haze = remember { HazeState() }
    val barShown = !selecting && !archivedView
    Column(
        modifier.fillMaxHeight().then(if (permanent) Modifier else Modifier.widthIn(max = DrawerWidth)).fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))
            .testTag("drawer"),
    ) {
        // Header: The logo and "ULTRON-PRO" are meant to be seen, without a background or underneath, left blank below to separate the function list; You need to press the settings button, making a glass circle directly above the "New Dialogue" at the bottom
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = DrawerEdge, end = DrawerRowOuter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UltronProLogo(28.dp, shape = SquircleShape)
            Spacer(Modifier.width(10.dp))
            // System word, medium weight: "ULTRON-PRO" is just a signature and does not compete for the following features
            Text("ULTRON-PRO", style = UltronProType.Title.copy(fontSize = 20.sp, fontWeight = WordmarkWeight), color = c.ink)
            Spacer(Modifier.weight(1f))
            // Multiple selections enter from the menu by long-pressing; After entering, switch to "Cancel" here, and the Back key will also exit
            if (selecting) HeaderAction(stringResource(R.string.cancel), "drawer-select-cancel", c.ink2, onExitSelect)
            else {
                onUpdate?.let { UpdateButton(haze, it); Spacer(Modifier.width(10.dp)) }
                NewChatButton(haze, onClick = onNew)
            }
        }
        Spacer(Modifier.height(10.dp))
        // User-made content and commonly used functions; Only the configuration is placed in the settings
        val entries = listOf(
            // Look for ULTRON-PRO outside your phone: other AI can use it to send tasks from chat apps; The Earth is left to the browser, where links and conversation bubbles are used
            DrawerEntry("connect", UltronProIcons.Link, stringResource(R.string.mcp_title), "drawer-connect-ai", onConnectAi),
            DrawerEntry("channels", UltronProIcons.Chats, stringResource(R.string.messaging_channels_title), "drawer-channels", onChannels),
            DrawerEntry("saved", UltronProIcons.Star, stringResource(R.string.recommendations_title), "drawer-saved-tasks", onSavedTasks),
            DrawerEntry("plans", UltronProIcons.Clock, stringResource(R.string.drawer_plans), "drawer-plans", onPlans),
            // Folders are reserved for projects, and file libraries are used for document icons
            DrawerEntry("files", UltronProIcons.Doc, stringResource(R.string.file_library_title), "drawer-files", onFiles),
            DrawerEntry("browser", UltronProIcons.Globe, stringResource(R.string.drawer_browser), "drawer-browser", onBrowser),
            DrawerEntry("mini", UltronProIcons.Cube, stringResource(R.string.miniapp_flag_title), "drawer-miniapps", onMiniApps),
            DrawerEntry("calls", UltronProIcons.Handset, stringResource(R.string.drawer_calls), "drawer-calls", onCalls),
            DrawerEntry("teach", UltronProIcons.Hand, stringResource(R.string.teach_title), "drawer-teach", onTeach),
            // Projects are an advanced usage: if you don't have a project yet, the new entry points are listed here (by default, under 'More'); After building a project, there is a "Project" section below, and the "+" next to the title is the entrance. This will not be repeated here
            DrawerEntry("project", UltronProIcons.FolderPlus, stringResource(R.string.drawer_new_project), "drawer-new-project", onNewProject),
        ).filter { it.key != "project" || !showProjectsSection }
        // During search, filter the search box below by archive status; There is no search in the archive view, so naturally, this row is not present either
        if (searchActive && !selecting) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        // The scrolling position of the regular list is preserved during drawer collapse and cut-in search/archive; Do not mount LazyColumn when folded to avoid the empty list clipping positions back to the top
        val normalList = rememberLazyListState()
        val normalFirst = drawerNormalFirstKey(sections, showProjectsSection, hasArchiveEntry = !selecting && archived.isNotEmpty())
        var lastNormalFirst by remember { mutableStateOf<String?>(null) }
        val mode = when {
            searchActive -> DrawerListMode.Search
            archivedView -> DrawerListMode.Archive
            else -> DrawerListMode.Normal
        }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        // Archive views are grouped by this week / this month / earlier; The grouping follows the list
        val archiveGrouping = remember(archived) { archiveGroups(archived, System.currentTimeMillis()) }
        Box(Modifier.fillMaxWidth().weight(1f).imePadding()) {
        if (open) {
            key(mode) {
                val list = when (mode) {
                    DrawerListMode.Normal -> normalList
                    DrawerListMode.Search, DrawerListMode.Archive -> rememberLazyListState()
                }
                if (mode == DrawerListMode.Normal) {
                    LaunchedEffect(normalFirst) {
                        val firstVisibleKey = normalList.layoutInfo.visibleItemsInfo.firstOrNull()?.key
                        if (shouldResetDrawerScrollToTop(lastNormalFirst, normalFirst, firstVisibleKey, normalList.firstVisibleItemScrollOffset)) {
                            normalList.requestScrollToItem(0)
                        }
                        lastNormalFirst = normalFirst
                    }
                } else if (mode == DrawerListMode.Search) {
                    LaunchedEffect(query, searchFilter) {
                        list.requestScrollToItem(0)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize().hazeSource(haze), state = list,
                    // Leave the glass bottom rail at the bottom, and the last bar can be rolled up to expose it
                    contentPadding = PaddingValues(bottom = if (barShown) 84.dp else 12.dp),
                ) {
                    if (searchActive) {
                        item("h-search") { SectionLabel(stringResource(R.string.drawer_search_results)) }
                        // Constant prompt while scanning the main text; When the title hit is listed, it also prompts, indicating the result will be completed
                        if (search?.searching != false) item("searching") { SearchHint(stringResource(R.string.drawer_searching)) }
                        items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                            // When "only view archived," every row is archived and no need to mark again; Other filters use the archive icon to mark saved conversations
                            ConversationEntry(
                                it, onOpen, onActions, terms,
                                selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                showArchivedMark = searchFilter != SearchArchiveFilter.Archived, showProjectMark = true,
                            )
                        }
                        if (search != null && !search.searching && search.hits.isEmpty()) {
                            item("search-empty") { SearchEmpty(query) }
                        }
                        if (search?.truncated == true) {
                            item("search-more") { SearchHint(stringResource(R.string.drawer_search_truncated, ConversationSearch.MAX_HITS)) }
                        }
                    } else if (archivedView) {
                        item("h-archive") { ArchiveHeader(archived.size, onExitArchive) }
                        if (archived.isEmpty()) item("archive-empty") { ArchiveEmpty() }
                        archiveGrouping.forEach { group ->
                            item("h-archive-${group.period.name}") { SectionLabel(archivePeriodLabel(group.period)) }
                            items(group.rows, key = { "a-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, showArchivedMark = false, showProjectMark = true,
                                    selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    } else {
                        // The feature list always occupies the first item; when searching or multi-selecting, just don't draw it: removing and re-placing the entire item will cause the list to be positioned by pressing the next item, and when it returns, the feature list will be scrolled up and no longer visible
                        item("nav") {
                            if (!searchMode && !selecting) {
                                Column {
                                    DrawerNavList(entries, Modifier.padding(top = 2.dp, bottom = 4.dp))
                                    if (permanent) onShowScreen?.let {
                                        Column(Modifier.padding(horizontal = 12.dp)) { NavEntry(UltronProIcons.Screens, stringResource(R.string.screens_preview), onClick = it) }
                                    }
                                }
                            }
                        }
                        if (sections.running.isNotEmpty()) {
                            item("h-running") { SectionLabel(stringResource(R.string.drawer_running)) }
                            items(sections.running, key = { "r-${it.id}" }) {
                                ConversationEntry(it, onOpen, onActions, selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect, showProjectMark = true)
                            }
                        }
                        if (showProjectsSection) {
                            item("h-projects") { ProjectsHeader(onNewProject = onNewProject) }
                            sections.projects.forEach { group ->
                                val collapsed = group.project.id in collapsedProjects
                                item("proj-h-${group.project.id}") {
                                    ProjectGroupHeader(
                                        project = group.project,
                                        count = group.rows.size,
                                        collapsed = collapsed,
                                        onToggle = { onToggleProject(group.project.id) },
                                        onNewChat = { onNewInProject(group.project.id) },
                                        onActions = { bounds -> onProjectActions(group.project, bounds) },
                                    )
                                }
                                if (!collapsed) {
                                    if (group.rows.isEmpty()) {
                                        item("proj-empty-${group.project.id}") {
                                            Text(
                                                stringResource(R.string.drawer_project_empty),
                                                Modifier.padding(start = ProjectContentStart, end = 20.dp, top = 2.dp, bottom = 6.dp),
                                                style = UltronProType.Hint, color = c.ink3,
                                            )
                                        }
                                    } else {
                                        items(group.rows, key = { "proj-${group.project.id}-${it.id}" }) {
                                            ConversationEntry(
                                                it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                                onToggleSelect = onToggleSelect, indent = ProjectRowIndent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (sections.pinned.isNotEmpty()) {
                            item("h-pinned") { SectionLabel(stringResource(R.string.drawer_pinned)) }
                            items(sections.pinned, key = { "p-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                        if (sections.recent.isNotEmpty()) {
                            item("h-recent") { SectionLabel(stringResource(R.string.drawer_recent)) }
                            items(sections.recent, key = { "c-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    }
                    if (!searchActive && !selecting && !archivedView && archived.isNotEmpty()) {
                        item("archive-entry") { ArchiveEntry(archived.size, onOpenArchive) }
                    }
                    item(DRAWER_END_KEY) { Box(Modifier.height(1.dp)) }
                }
            }
        }
        if (barShown) {
            // At the bottom of the screen, there is a faint gradient; the dialogue slides near the glass and gradually fades, not cut off in one stroke
            if (!searchMode) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(72.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, c.bg.copy(alpha = 0.75f)))),
                )
            }
            DrawerBottomBar(
                haze, searching = searchMode, canSearch = canSearch,
                query = query, onQueryChange = onQueryChange,
                onFocusChange = { searchFocused = it },
                onCancel = {
                    onQueryChange("")
                    focusManager.clearFocus()
                },
                settingsDot = !readiness(check).second,
                onSettings = onSettings,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
        // The progress/results of batch deletions remain at the bottom for a few seconds
        deleteBatch?.let { DeleteStatusBar(it) }
        archiveBatch?.let { ArchiveStatusBar(it) }
        if (!selecting) archiveUndo?.let { ArchiveUndoBar(it, onUndoArchive) }
        if (selecting) {
            val archivedSelection = if (searchResults == null) archivedView else searchResults.selectedArchiveState(selected, searchFilter)
            SelectBar(selectedCount, allSelected, onSelectAll, archivedSelection, onArchiveSelected, onUnarchiveSelected, onDeleteSelected)
        }
    }
}

private enum class DrawerListMode { Normal, Search, Archive }
