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
 * Sidebar: Slide out with the chat card from the starting side. The left side of the top is the logo, and the right side is the settings (problems to be solved or new versions have a little red dot);
 * The following is the list of functions (long drag-by-sort, "more" lines are dividing lines) and the following is the ongoing, project, top-of-the-post and recent dialogue;
 * There are two pieces of glass hanging at the bottom: the search box and the new conversation, and the conversation rolls under them. Click the search box to enter the search: the function list is hidden, only the results are listed, and the search bar moves up with the keyboard.
 * The drawer tube is opened and closed by the outside. Only the content is placed here, and what is clicked is handed over to the callback.
 */
@Composable
fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** The words in the search box; when it is not empty, the side bar enters the search results, and the entrance area gives way to the results. */
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    /** The results of the current query; [DrawerSearch.searching] is true when the search has not been completed. */
    search: DrawerSearch? = null,
    /** Display the search box if there is a search index; always display it if there is no dialogue. */
    canSearch: Boolean = false,
    /** Archive filtering of search results: All / Only unarchived / Only archived. */
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    /** What each function in the function list does when clicked. */
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    /** Let AI use ULTRON-PRO, message channel: the same page as entered in settings. */
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    /** There's a new version: Set the left-hand "update" button and click on the new version. */
    onUpdate: (() -> Unit)? = null,
    /** Long press a saved conversation: the operation menu will pop up in its place (pin to top, rename, delete); the position and size of that line in the window will be displayed. */
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    /** Multiple mode: Check box on the left of each line, one line tick; replace the bottom with "Selected N strip /: All / delete". */
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** Unarchive in batches. */
    onUnarchiveSelected: () -> Unit = {},
    /** Batch archiving. */
    onArchiveSelected: () -> Unit = {},
    /** The progress and results of batch deletion are displayed at the bottom and will be cleared outside after a few seconds after deletion. */
    deleteBatch: DeleteBatch? = null,
    /** The results of batch archiving; displayed at the bottom, will be cleared outside after a few seconds. */
    archiveBatch: ArchiveBatch? = null,
    /** The one just filed; the bottom shows "undo" and in a few seconds it's cleared out from the outside. */
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    /** Conversations listed in the archive view; in reverse order of archive time. */
    archived: List<DrawerConversation> = emptyList(),
    /** Looking at the archive view: the list is replaced by the archive dialog, and the search box and navigation portal are hidden. */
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
    // Click on the search box to enter the search: function list is closed and bottom bar replaced with a grey search box with " Cancel"; if you have words, the list is replaced with the result (retains the results from multiple search)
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
        // Header: logo and ULTRON-PRO are read, unfloored, empty below and separate from the functional list; settings are to be pressed, made into glass circles, at the bottom, directly above the "New Dialogue"
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = DrawerEdge, end = DrawerRowOuter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UltronProLogo(28.dp, shape = SquircleShape)
            Spacer(Modifier.width(10.dp))
            // System word, medium word heavy:「UltronPro* Just the signature *,Do not steal the functions below.
            Text("ULTRON-PRO", style = UltronProType.Title.copy(fontSize = 20.sp, fontWeight = WordmarkWeight), color = c.ink)
            Spacer(Modifier.weight(1f))
            // Multiples from long menu; replace "Close" here with "Return" keys that also exit
            if (selecting) HeaderAction(stringResource(R.string.cancel), "drawer-select-cancel", c.ink2, onExitSelect)
            else {
                onUpdate?.let { UpdateButton(haze, it); Spacer(Modifier.width(10.dp)) }
                NewChatButton(haze, onClick = onNew)
            }
        }
        Spacer(Modifier.height(10.dp))
        // Users ' own things and common functions; configuration only in settings
        val entries = listOf(
            // Find a ULTRON-PRO: other AI to use it, to start a mission from chat software; Earth to the browser, here with links and dialogue bubbles
            DrawerEntry("connect", UltronProIcons.Link, stringResource(R.string.mcp_title), "drawer-connect-ai", onConnectAi),
            DrawerEntry("channels", UltronProIcons.Chats, stringResource(R.string.messaging_channels_title), "drawer-channels", onChannels),
            DrawerEntry("saved", UltronProIcons.Star, stringResource(R.string.recommendations_title), "drawer-saved-tasks", onSavedTasks),
            DrawerEntry("plans", UltronProIcons.Clock, stringResource(R.string.drawer_plans), "drawer-plans", onPlans),
            // Folders left to items, document icons for file libraries
            DrawerEntry("files", UltronProIcons.Doc, stringResource(R.string.file_library_title), "drawer-files", onFiles),
            DrawerEntry("browser", UltronProIcons.Globe, stringResource(R.string.drawer_browser), "drawer-browser", onBrowser),
            DrawerEntry("mini", UltronProIcons.Cube, stringResource(R.string.miniapp_flag_title), "drawer-miniapps", onMiniApps),
            DrawerEntry("calls", UltronProIcons.Handset, stringResource(R.string.drawer_calls), "drawer-calls", onCalls),
            DrawerEntry("teach", UltronProIcons.Hand, stringResource(R.string.teach_title), "drawer-teach", onTeach),
            // The project is a step-by-step approach: a new entry line is set here (defaultly in "more"); the project is built and then there is a "project" section below which the "+" heading is the entry point, which is not repeated here
            DrawerEntry("project", UltronProIcons.FolderPlus, stringResource(R.string.drawer_new_project), "drawer-new-project", onNewProject),
        ).filter { it.key != "project" || !showProjectsSection }
        // Sift the archive status under the search box during search; there is no search in the archive view and naturally there is no line
        if (searchActive && !selecting) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        // Keeps the normal list scroll position during drawer close and cut for / archive; does not mount LazyColumn when closing, avoiding empty lists to wrap the position back to the top
        val normalList = rememberLazyListState()
        val normalFirst = drawerNormalFirstKey(sections, showProjectsSection, hasArchiveEntry = !selecting && archived.isNotEmpty())
        var lastNormalFirst by remember { mutableStateOf<String?>(null) }
        val mode = when {
            searchActive -> DrawerListMode.Search
            archivedView -> DrawerListMode.Archive
            else -> DrawerListMode.Normal
        }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        // Archive view by / this week; grouping by / earlier this month; grouping follows the list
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
                    // Keep the bottom of the glass and the last one will roll up and show up
                    contentPadding = PaddingValues(bottom = if (barShown) 84.dp else 12.dp),
                ) {
                    if (searchActive) {
                        item("h-search") { SectionLabel(stringResource(R.string.drawer_search_results)) }
                        // Always hint while cleaning the text; also hint when the title is already listed, indicating that the result will be completed
                        if (search?.searching != false) item("searching") { SearchHint(stringResource(R.string.drawer_searching)) }
                        items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                            // "Only archived" is archived for each line, without re-marking; the rest of the filters are marked with a small archive icon to put together the conversation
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
                        // The feature list is always the first one, and search, multi-select is just not painting: remove the whole item and put it back in the next position, and then the feature list is rolled up and not visible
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
            // The bottom layer of the screen is a light gradient, and the conversation is falling down near the glass, not cut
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
        // Batch deleted progress / results at the bottom for seconds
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
