package com.wangzan101.ultronpro.chat.ui

import android.graphics.Bitmap
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.export.ExportConversationDialog
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import androidx.compose.runtime.mutableStateOf
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.chat.ProjectDeleteImpact
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.chat.ConversationSearch
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.ui.components.GlassBlurSupported
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlin.math.roundToInt
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.browser.ui.findActivity
import com.wangzan101.ultronpro.ui.LocalAdaptiveLayout

/**
 * The conversation page and its sidebar: The menu in the upper left corner slides out of the sidebar from the left, with a layer of mask outside; click on the mask, slide to the left, and press return to close it.
 * The dialogue list is preheated and refreshed in the back. You can return from another page and press [reopen] to restore the sidebar on the spot. [content] gets the Open Sidebar and puts it on the menu button.
 */
@Composable
fun ChatWithDrawer(
    vm: ChatViewModel,
    check: Prerequisites.Check,
    reduceMotion: Boolean,
    conversations: () -> List<ConversationSummary>,
    /** Changed conversations in the store (see `ConversationStore.changes`); conversations saved elsewhere when the sidebar is open are also listed on the spot. */
    conversationChanges: Flow<String> = emptyFlow(),
    /** Give a good title to the conversation; the name can also be called when the current conversation has not been saved in the list (the task has just started). */
    conversationTitle: (String) -> String? = { null },
    /** The index used for sidebar search; if there is no index, the search box will not be displayed in the sidebar. */
    search: ConversationSearch? = null,
    /** What each function in the sidebar function list does when clicked. */
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onAbout: () -> Unit = {},
    /** There are new versions: The top sidebar sets the left-hand "update " button. */
    onUpdate: (() -> Unit)? = null,
    /** The page entered from the sidebar has just returned: open the sidebar on the spot and return to the way it was before entering. */
    reopen: Boolean = false,
    onReopened: () -> Unit = {},
    frames: StateFlow<Bitmap?>? = null,
    operationRun: (String) -> com.wangzan101.ultronpro.task.TaskRun? = { null },
    chatActive: Boolean = true,
    onRegularChat: () -> Unit = {},
    /** Changes when externally jumping back to the dialog page: If the return key was left in the expanded sidebar before, the sidebar will be closed on the spot. */
    resetKey: Int = 0,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    // Chat pages with white bottoms, ULTRON-PRO answers with white bubbles that float from shadows
    val chatColors = UltronProTheme.colors.let { base -> androidx.compose.runtime.remember(base) { base.forChat() } }
    androidx.compose.runtime.CompositionLocalProvider(
        com.wangzan101.ultronpro.ui.theme.LocalUltronProColors provides chatColors,
        com.wangzan101.ultronpro.ui.LocalMarkdownLook provides androidx.compose.runtime.remember(chatColors) { chatMarkdownLook(chatColors) },
    ) {
    val adaptive = LocalAdaptiveLayout.current
    val permanent = adaptive.hasNavigation
    val ui by vm.ui.collectAsState()
    val runId = ui.exchanges.lastOrNull()?.runId
    var preferConversations by rememberSaveable(ui.conversationId, runId) { mutableStateOf(false) }
    val screenAvailable = chatActive && permanent && frames != null && ui.pip.visible
    val screenDocked = screenAvailable && !ui.pip.closed && !preferConversations
    // Create directly in the expanded state when returning from the sidebar page, retaining the first frame behavior fixed by upstream.
    val drawer = rememberChatDrawerState(if (reopen && !permanent) DrawerValue.Open else DrawerValue.Closed)
    val backProgress = remember { Animatable(0f) }
    var drawerWidthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reopen, permanent) {
        if (permanent) drawer.snapTo(DrawerValue.Closed)
        if (reopen) {
            preferConversations = true
            onReopened()
        }
    }
    val others by vm.otherRunning.collectAsState()
    val runningByShown by vm.runningByShown.collectAsState()
    fun close(then: () -> Unit = {}) {
        scope.launch {
            if (reduceMotion) drawer.snapTo(DrawerValue.Closed) else drawer.close()
        }
        then()
    }
    /** Go to another page: close the sidebar on the spot first, and it will be closed when you come back. */
    fun leave(go: () -> Unit) {
        scope.launch { drawer.snapTo(DrawerValue.Closed) }
        go()
    }
    // Prepare the list as soon as the finger is pulled, instead of jumping from blank to history after half the process; and then clearing the search and other states after completely withdrawing it.
    val open by remember(drawer, permanent) {
        derivedStateOf {
            permanent || drawer.targetValue == DrawerValue.Open || drawer.isOpen ||
                (drawerWidthPx > 0 && drawer.currentOffset.isFinite() && drawer.currentOffset > -drawerWidthPx + 0.5f)
        }
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(open, permanent) {
        if (open && !permanent) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    /** The words in the search box and the results that have been obtained; the sidebar will be cleared when it is closed. */
    var query by remember { mutableStateOf("") }
    var searchOutcome by remember { mutableStateOf<SearchOutcome?>(null) }
    /** Search results filed for filtering; sidebar closed back to "all". */
    var searchFilter by remember { mutableStateOf(SearchArchiveFilter.All) }
    /** Multi-select mode: After entering, each row can be checked, and the bottom is replaced by an operation bar for batch deletion; exit when the side bar is closed. */
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Keeps the hits that you see on time and long during multiple selections, and avoids rear-text searches or re-showing or replacing the selected rows.
    var selectionSearch by remember { mutableStateOf<SearchOutcome?>(null) }
    fun exitSelection() {
        selecting = false
        selected = emptySet()
        selectionSearch = null
    }
    /** Archive view: The list is replaced by the collapsed conversations; exit when the sidebar is closed. */
    var archivedView by remember { mutableStateOf(false) }
    /** Batch deletion (conversation number) waiting for user confirmation. */
    var confirmingMany by remember { mutableStateOf<List<String>?>(null) }
    val deleteBatch by vm.deleteBatch.collectAsState()
    /** Results of batch archiving; stay at the bottom for a few seconds. */
    var archiveBatch by remember { mutableStateOf<ArchiveBatch?>(null) }
    LaunchedEffect(archiveBatch) {
        if (archiveBatch != null) {
            delay(3_000)
            archiveBatch = null
        }
    }
    /** The one that was just filed; the "undo" at the bottom for a few seconds. */
    var archiveUndo by remember { mutableStateOf<ArchiveUndo?>(null) }
    LaunchedEffect(archiveUndo) {
        if (archiveUndo != null) {
            delay(4_000)
            archiveUndo = null
        }
    }
    /** The project is being published in the Ministry of Information and Communications, which is currently being published in the Ministry of Information and Communications, and is being "unrecovered" once; without filing success (on a mission to run), it is not a hint. */
    fun archiveWithUndo(id: String, title: String) {
        if (vm.archiveConversation(id)) archiveUndo = ArchiveUndo(id, title)
    }
    // Delete result for seconds at the bottom; do not move it before the next batch starts
    LaunchedEffect(deleteBatch) {
        val batch = deleteBatch ?: return@LaunchedEffect
        if (batch.finished) {
            delay(if (batch.failed == 0) 2_500L else 5_000L)
            vm.clearDeleteBatch()
        }
    }
    LaunchedEffect(open, search) {
        if (!open) {
            query = ""
            searchOutcome = null
            searchFilter = SearchArchiveFilter.All
            exitSelection()
            archivedView = false
            archiveBatch = null
            archiveUndo = null
            // The text index is only useful when the sidebar is open, and it's off, and it won't always be in the body of all the conversations for long
            search?.clear()
        }
    }
    // Returns to exit the / archive / search first, then close the sidebar. Turn back the system when you close, and do not treat return as an open menu.
    // The dialogue pages contain boards, drawings, etc., and return to the inner layer before they are processed here.
    val activity = LocalContext.current.findActivity()
    val context = LocalContext.current
    val nestedDrawerView = selecting || archivedView || query.isNotEmpty()
    BackHandler(enabled = open && nestedDrawerView) {
        when {
            selecting -> exitSelection()
            archivedView -> archivedView = false
            query.isNotEmpty() -> query = ""
            else -> close()
        }
    }
    // When swiping left from the chat page exposed on the right, the system may take over and return first. Directly follow the return progress,
    // Instead of releasing your fingers, you suddenly start another set of animations; cancel the return and smooth back to the expansion.
    PredictiveBackHandler(enabled = !permanent && open && !nestedDrawerView) { progress ->
        try {
            progress.collect { backProgress.snapTo(it.progress) }
            if (reduceMotion) drawer.snapTo(DrawerValue.Closed) else drawer.close()
            backProgress.snapTo(0f)
        } catch (cancelled: CancellationException) {
            scope.launch {
                if (reduceMotion) backProgress.snapTo(0f)
                else backProgress.animateTo(0f, tween(180, easing = UltronProMotion.Decelerate))
            }
            throw cancelled
        }
    }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(conversationChanges) { conversationChanges.collect { revision++ } }
    val deleted by vm.deleted.collectAsState()
    /** The long-pressed item and its position in the window; the menu is open (the folding animation will not be cleared until the closing animation is played). */
    var acting by remember { mutableStateOf<DrawerConversationAction?>(null) }
    var actingProject by remember { mutableStateOf<Pair<Project, Rect>?>(null) }
    var creatingProject by remember { mutableStateOf(false) }
    var renamingProject by remember { mutableStateOf<Project?>(null) }
    var envProject by remember { mutableStateOf<Project?>(null) }
    var confirmingProject by remember { mutableStateOf<Pair<Project, ProjectDeleteImpact>?>(null) }
    /** The progress of the menu appearing: 0 means no, 1 means it is completely out; it will be in place when the animation is turned off. */
    val lift = remember { Animatable(0f) }
    LaunchedEffect(adaptive) {
        acting = null
        actingProject = null
        lift.snapTo(0f)
    }
    LaunchedEffect(acting, actingProject) {
        if (acting != null || actingProject != null) {
            if (reduceMotion) lift.snapTo(1f) else lift.animateTo(1f, tween(MENU_IN_MS, easing = UltronProMotion.Decelerate))
        }
    }
    /** Collapse the menu: play the animation that appears backwards, and then clear it after playing; [then] do it on the spot (you don’t have to wait for the menu to be closed to change the name or delete the pop-up window). */
    fun closeMenu(then: () -> Unit = {}) {
        then()
        scope.launch {
            if (reduceMotion) lift.snapTo(0f) else lift.animateTo(0f, tween(MENU_OUT_MS, easing = UltronProMotion.Decelerate))
            acting = null
            actingProject = null
        }
    }
    /** The one being renamed. */
    var renaming by remember { mutableStateOf<DrawerConversation?>(null) }
    var exporting by remember { mutableStateOf<DrawerConversation?>(null) }
    /** The article to be deleted and what will happen if it is deleted; the confirmation pop-up window is open. */
    var confirming by remember { mutableStateOf<Pair<DrawerConversation, DeleteImpact>?>(null) }
    var lastReset by remember { mutableIntStateOf(resetKey) }
    LaunchedEffect(resetKey) {
        if (resetKey != lastReset) {
            lastReset = resetKey
            acting = null
            actingProject = null
            creatingProject = false
            renamingProject = null
            confirmingProject = null
            renaming = null
            confirming = null
            exitSelection()
            archivedView = false
            confirmingMany = null
            archiveBatch = null
            archiveUndo = null
            query = ""
            searchOutcome = null
            searchFilter = SearchArchiveFilter.All
            drawer.snapTo(DrawerValue.Closed)
        }
    }
    val menuOpen = acting != null || actingProject != null
    val projects by vm.projects.collectAsState()
    val collapsedProjects by vm.collapsedProjects.collectAsState()
    val drawerColors = UltronProTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(UltronProTheme.colors.bg)) {
        // Consistent with the reference, it occupies 85% of the width of the mobile phone; narrow windows also leave at least 48dp for click/left swipe to retract.
        val drawerWidth = minOf(DrawerWidth, maxWidth * 0.85f, (maxWidth - 48.dp).coerceAtLeast(0.dp))
        AdaptiveChatNavigation(
            layout = adaptive,
            // The whole screen (dialogue page and sidebar) is blurry when the menu is open (Andrey 12 up; only darker earlier) and accessible to the menu only
            modifier = if (!menuOpen) Modifier else Modifier
                .then(
                    if (GlassBlurSupported) Modifier.graphicsLayer {
                        val r = MenuBlur.toPx() * lift.value
                        renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
                    } else Modifier,
                )
                .clearAndSetSemantics {},
            drawerContent = {
                // Preheat list of the IO threads in advance, followed by the most recent snapshot; no syncs are made for the session file without dragging the initial frame from the start.
                val readHistory by rememberUpdatedState(conversations)
                val history by produceState(emptyList<ConversationSummary>(), open, revision) {
                    value = withContext(Dispatchers.IO) { readHistory() }
                }
                val drafts by vm.draftConversations.collectAsState()
                val cached by produceState(emptyList<ConversationSummary>(), history, drafts, revision) {
                    // Draft metadata are also merged backstage; only snapshots are combined when drafts are entered, and the session directory is not re-routed for each word.
                    value = withContext(Dispatchers.IO) { vm.withDrafts(history) }
                }
                val all = remember(open, cached) { if (open) cached else emptyList() }
                val readTitle by rememberUpdatedState(conversationTitle)
                val stored by produceState<String?>(null, open, revision, ui.conversationId) {
                    val id = ui.conversationId
                    value = if (open && id != null) withContext(Dispatchers.IO) { readTitle(id) } else null
                }
                val last = ui.exchanges.lastOrNull()
                val busy = vm.busy()
                // The company's sending is in the middle of a chat: the chat itself is busy, the dispatch is still on the way
                val deskLine = deskWorkLine(ui.conversationId, runningByShown, vm::runningGoal)
                val running = busy || deskLine != null
                val current = CurrentConversation(
                    ui.conversationId, running,
                    stored ?: ChatCopy.title(ui.exchanges),
                    if (busy) ChatCopy.subtitle(last, last?.let(vm::livePlace))?.first.orEmpty() else deskLine.orEmpty(),
                )
                // Search candidates: The title is changed to the face shown in the sidebar (delegate the attachment line, web description) and is consistent with what is seen on the line; then you are screened for archiving status.
                val candidates = remember(all, deleted, searchFilter) { drawerSearchCandidates(all, deleted, searchFilter) }
                val engine = search
                LaunchedEffect(open, query, revision, candidates, engine) {
                    val q = query.trim()
                    if (engine == null || !open || q.isEmpty()) {
                        searchOutcome = null
                        return@LaunchedEffect
                    }
                    // There is no searchable conversation under this filter: give the result directly to empty, so that the interface does not stop in search
                    if (candidates.isEmpty()) {
                        searchOutcome = SearchOutcome(q, emptyList(), searching = false)
                        return@LaunchedEffect
                    }
                    // No matter what the title is, you should list it first; you can change it after you've cleaned it up
                    searchOutcome = SearchOutcome(q, engine.titleMatches(q, candidates), searching = true)
                    delay(180)
                    val result = withContext(Dispatchers.IO) { engine.search(q, candidates) }
                    searchOutcome = SearchOutcome(q, result.hits, searching = false, truncated = result.truncated)
                }
                val byId = remember(candidates) { candidates.associateBy { it.id } }
                val now = System.currentTimeMillis()
                val runningIds = remember(others, ui.conversationId, running) {
                    (others + listOfNotNull(ui.conversationId?.takeIf { running })).toSet()
                }
                val projectNames = remember(projects) { projects.associate { it.id to it.name } }
                val visibleSearch = (selectionSearch ?: searchOutcome)
                    ?.takeIf { !archivedView && query.isNotBlank() && it.query == query.trim() }
                val searchView = visibleSearch?.let { outcome ->
                    DrawerSearch(
                        outcome.hits.mapNotNull { hit ->
                            val s = byId[hit.id] ?: return@mapNotNull null
                            val time = if (s.updatedAt != 0L) conversationTime(s.updatedAt, now) else ""
                            drawerEntry(
                                s, ui.conversationId, running = hit.id in runningIds,
                                time = time, subtitle = hit.snippet.orEmpty(), target = hit.target,
                                projectName = s.projectId?.let(projectNames::get),
                            )
                        },
                        outcome.searching && selectionSearch == null,
                        outcome.truncated,
                    )
                }
                // The deleted conversation is off the scene, not until the backstage is finished
                val pendingReplyTitles by vm.pendingReplyTitles.collectAsState()
                val sections = remember(all, current, others, runningByShown, deleted, projects, pendingReplyTitles) {
                    drawerSections(all.filter { it.id !in deleted }, current, others.filter { it !in deleted }, vm::runningGoal, System.currentTimeMillis(), projects = projects,
                        pendingReplyTitles = pendingReplyTitles.filterKeys { it !in deleted },
                        otherSubtitle = { id -> deskWorkLine(id, runningByShown, vm::runningGoal) })
                }
                // Lines in the archive view: in reverse order of filing time, most recently collected in front; how long did the subtitles cover the items and the archive?
                val archivedRows = remember(all, current, deleted, runningIds, projectNames) {
                    val now = System.currentTimeMillis()
                    all.filter { it.id !in deleted && it.archivedAt != null }
                        .sortedByDescending { it.archivedAt }
                        .map { s ->
                            drawerEntry(
                                s, current.id, running = s.id in runningIds,
                                time = if (s.updatedAt != 0L) conversationTime(s.updatedAt, now) else "",
                                subtitle = s.archivedAt?.let { archivedAgo(it, now) }.orEmpty(),
                                projectName = s.projectId?.let(projectNames::get),
                            )
                        }
                }
                // The dialogue that was deleted elsewhere would be removed from the list and the check.
                val selectableIds = remember(sections, archivedRows, archivedView, searchView) {
                    drawerSelectableIds(sections, archivedRows, archivedView, searchView)
                }
                LaunchedEffect(selectableIds) { selected = selected intersect selectableIds }
                // Switch between normal sidebars and archive view, tick not to pass
                LaunchedEffect(archivedView) {
                    exitSelection()
                }
                ChatDrawer(
                    check, sections,
                    modifier = (if (permanent) Modifier else Modifier.width(drawerWidth)).onSizeChanged { drawerWidthPx = it.width }.offset {
                        val offset = drawer.currentOffset
                        val reveal = if (offset.isFinite()) (drawerWidthPx + offset).coerceIn(0f, drawerWidthPx.toFloat()) else 0f
                        IntOffset(-(reveal * backProgress.value).roundToInt(), 0)
                    },
                    // Share the background with the outer layer so that the outer shadows of the upper and lower corners of the chat card are fully displayed.
                    containerColor = Color.Transparent,
                    permanent = permanent,
                    open = open,
                    onShowScreen = if (screenAvailable) ({ preferConversations = false; vm.expandPip() }) else null,
                    onPlans = { leave(onPlans) },
                    onMiniApps = { leave(onMiniApps) },
                    onFiles = { leave(onFiles) },
                    onSavedTasks = { leave(onSavedTasks) },
                    onBrowser = { leave(onBrowser) },
                    onTeach = { leave(onTeach) },
                    onCalls = { leave(onCalls) },
                    onConnectAi = { leave(onConnectAi) },
                    onChannels = { leave(onChannels) },
                    query = query,
                    onQueryChange = { query = it },
                    search = searchView,
                    canSearch = search != null,
                    searchFilter = searchFilter,
                    onSearchFilterChange = { searchFilter = it },
                    onNew = { close { vm.newConversation(); onRegularChat() } },
                    onSettings = { leave(onSettings) },
                    onAbout = { leave(onAbout) },
                    onUpdate = onUpdate,
                    onActions = { item, bounds ->
                        if (item.id != null) acting = DrawerConversationAction(item, bounds, visibleSearch)
                    },
                    onOpen = { item ->
                        close {
                            onRegularChat()
                            val id = item.id
                            when {
                                id == null -> Unit
                                item.target != null -> vm.openConversationAt(id, item.target)
                                id == ui.conversationId -> Unit
                                item.running -> vm.switchTo(id)
                                else -> vm.openConversation(id)
                            }
                        }
                    },
                    selecting = selecting,
                    selected = selected,
                    onExitSelect = ::exitSelection,
                    onToggleSelect = { item ->
                        item.id?.let { id -> selected = if (id in selected) selected - id else selected + id }
                    },
                    onSelectAll = {
                        selected = if (selectableIds.isNotEmpty() && selectableIds.all { it in selected }) emptySet() else selectableIds
                    },
                    onDeleteSelected = {
                        val ids = selectableIds.filter { it in selected }
                        if (ids.isNotEmpty()) confirmingMany = ids
                    },
                    onUnarchiveSelected = {
                        val ids = selectableIds.filter { it in selected }
                        if (ids.isNotEmpty()) {
                            exitSelection()
                            vm.unarchiveConversations(ids)
                        }
                    },
                    onArchiveSelected = {
                        val ids = selectableIds.filter { it in selected }
                        if (ids.isNotEmpty()) {
                            exitSelection()
                            val archived = vm.archiveConversations(ids)
                            archiveBatch = ArchiveBatch(archived, ids.size - archived)
                        }
                    },
                    deleteBatch = deleteBatch,
                    archiveBatch = archiveBatch,
                    archiveUndo = archiveUndo,
                    onUndoArchive = {
                        val undo = archiveUndo
                        archiveUndo = null
                        undo?.let { vm.unarchiveConversation(it.id) }
                    },
                    archived = archivedRows,
                    archivedView = archivedView,
                    onOpenArchive = { archivedView = true },
                    onExitArchive = {
                        archivedView = false
                        exitSelection()
                    },
                    showProjectsSection = projects.isNotEmpty(),
                    collapsedProjects = collapsedProjects,
                    onToggleProject = vm::toggleProjectCollapsed,
                    onNewProject = { creatingProject = true },
                    onNewInProject = { pid -> close { vm.newConversation(pid); onRegularChat() } },
                    onProjectActions = { project, bounds -> actingProject = project to bounds },
                )
            },
            sideContent = if (screenDocked) ({
                val run = ui.conversationId?.let(operationRun)
                val liveFrame by (run?.frames ?: frames!!).collectAsState()
                var lastFrame by remember(ui.conversationId, runId) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(liveFrame) { liveFrame?.let { lastFrame = it } }
                val previewFrame = liveFrame ?: lastFrame.takeIf { ui.pip.mode == PipMode.Done }
                val showConversations = { preferConversations = true }
                val closeScreen = { preferConversations = true; vm.closePip() }
                if (run != null) InteractiveOperationScreen(run, previewFrame, ui.pip.mode, showConversations, closeScreen)
                else OperationScreenPane(previewFrame, ui.pip.mode, showConversations, closeScreen)
            }) else null,
            drawerGesturesEnabled = chatActive,
            compactContent = { navigation, detail ->
                ChatNavigationDrawer(
                    drawerContent = navigation,
                    drawerState = drawer,
                    contentOffset = {
                        val offset = drawer.currentOffset
                        val reveal = if (offset.isFinite()) (drawerWidthPx + offset).coerceIn(0f, drawerWidthPx.toFloat()) else 0f
                        reveal * (1f - backProgress.value)
                    },
                    onDismiss = { close() },
                    // Draws the sidebar (with a tailing) from the dialogue page to the right; and rolls the contents (blank tables, code blocks, etc.) that can roll around.
                    // Saves the edge of the screen for the system to return; the sidebar is left open and the sidebar is closed and returned to the system.
                    gesturesEnabled = !menuOpen,
                ) { detail() }
            },
        ) {
            // Use the same real-time displacement of the drawer, the width of the chat page remains unchanged, and it moves with the hand along with the sidebar; the animation cannot only be played after letting go.
            // The offset will automatically mirror the RTL and be consistent with the starting edge of the Material drawer.
            Box(
                (if (permanent) Modifier else Modifier.offset {
                    val offset = drawer.currentOffset
                    val push = if (offset.isFinite()) (drawerWidthPx + offset).coerceIn(0f, drawerWidthPx.toFloat()) else 0f
                    IntOffset((push * (1f - backProgress.value)).roundToInt(), 0)
                }.fillMaxSize().graphicsLayer {
                    val offset = drawer.currentOffset
                    val progress = if (drawerWidthPx > 0 && offset.isFinite())
                        ((drawerWidthPx + offset) / drawerWidthPx).coerceIn(0f, 1f) * (1f - backProgress.value) else 0f
                    // The chat page of the current Kimi is turned back into a floating card: only a slight reduction vertically, and the text is not narrowed horizontally.
                    scaleY = 1f - 0.04f * progress
                    shape = DrawerCardShape(progress)
                    clip = progress > 0f
                    shadowElevation = 16.dp.toPx() * progress
                    // The reference diagram is a soft shadow around the perimeter, which reduces the heavy shadow projected down by the Android default.
                    ambientShadowColor = drawerColors.floatShadow
                    spotShadowColor = drawerColors.floatShadow.copy(alpha = 0.18f)
                }.background(UltronProTheme.colors.bg).drawWithContent {
                    drawContent()
                    val offset = drawer.currentOffset
                    val progress = if (drawerWidthPx > 0 && offset.isFinite())
                        ((drawerWidthPx + offset) / drawerWidthPx).coerceIn(0f, 1f) * (1f - backProgress.value) else 0f
                    // The dark theme is not visible and the edge of the theme is kept in the card boundary.
                    if (drawerColors.isDark && progress > 0f) drawRoundRect(
                        color = drawerColors.edge.copy(alpha = drawerColors.edge.alpha * progress),
                        cornerRadius = CornerRadius(32.dp.toPx() * progress, 32.dp.toPx() * progress / (1f - 0.04f * progress)),
                        style = Stroke(1.dp.toPx()),
                    )
                }
                    .then(if (open) Modifier.clearAndSetSemantics {} else Modifier)
                    .testTag("drawer-chat")).fillMaxSize(),
            ) {
                CompositionLocalProvider(LocalOperationScreenDocked provides screenDocked) {
                    content {
                        preferConversations = true
                        if (!permanent) scope.launch { if (reduceMotion) drawer.snapTo(DrawerValue.Open) else drawer.open() }
                    }
                }
                // Wax the chat with your hands and keep your visual focus in the sidebar; read-out slots at the drawing stage, without allowing the entire page to be restructured.
                if (!permanent) Box(Modifier.fillMaxSize().drawBehind {
                    val offset = drawer.currentOffset
                    val progress = if (drawerWidthPx > 0 && offset.isFinite())
                        ((drawerWidthPx + offset) / drawerWidthPx).coerceIn(0f, 1f) * (1f - backProgress.value) else 0f
                    drawRect(color = drawerColors.bg, alpha = 0.45f * progress)
                })
            }
        }
        acting?.let { (item, bounds, searchAtLongPress) ->
            val id = item.id ?: return@let
            ConversationMenu(
                item, bounds, progress = { lift.value },
                onPin = { closeMenu { vm.setPinned(id, !item.pinned) } },
                onArchive = { closeMenu { archiveWithUndo(id, item.title) } },
                onUnarchive = { closeMenu { vm.unarchiveConversation(id) } },
                onRename = { closeMenu { renaming = item } },
                onTerminal = { closeMenu { activity?.let { a -> com.wangzan101.ultronpro.ui.terminal.TerminalLauncher.open(a, id, item.title) } } },
                onExport = { closeMenu { exporting = item } },
                onDelete = { closeMenu { confirming = item to vm.deleteImpact(id) } },
                onSelect = {
                    closeMenu {
                        archiveUndo = null
                        selectionSearch = searchAtLongPress
                        selected = setOf(id)
                        selecting = true
                        if (searchAtLongPress != null) {
                            focus.clearFocus()
                            keyboard?.hide()
                        }
                    }
                },
                onDismiss = { closeMenu() },
            )
        }
        actingProject?.let { (project, bounds) ->
            ProjectMenu(
                project, bounds, progress = { lift.value },
                onNewChat = { closeMenu { close { vm.newConversation(project.id); onRegularChat() } } },
                onRename = { closeMenu { renamingProject = project } },
                onEnv = { closeMenu { envProject = project } },
                onTerminal = {
                    closeMenu {
                        activity?.let { a ->
                            com.wangzan101.ultronpro.ui.terminal.TerminalLauncher.openWorkspace(a, WorkspaceKey.Project(project.id), project.name)
                        }
                    }
                },
                onDelete = { closeMenu { confirmingProject = project to vm.projectDeleteImpact(project.id) } },
                onDismiss = { closeMenu() },
            )
        }
    }
    if (creatingProject) {
        ProjectNameDialog(
            title = stringResource(R.string.drawer_project_new_title),
            initial = "",
            confirmTag = "confirm-create-project",
            description = stringResource(R.string.drawer_project_new_desc),
            placeholder = stringResource(R.string.drawer_project_name_example),
            onSave = { name ->
                creatingProject = false
                vm.createProject(name)?.getOrNull()?.let { p ->
                    close { vm.newConversation(p.id); onRegularChat() }
                }
            },
            onDismiss = { creatingProject = false },
        )
    }
    renamingProject?.let { project ->
        ProjectNameDialog(
            title = stringResource(R.string.drawer_project_rename_title),
            initial = project.name,
            confirmTag = "confirm-rename-project",
            onSave = { name ->
                renamingProject = null
                vm.renameProject(project.id, name)
            },
            onDismiss = { renamingProject = null },
        )
    }
    envProject?.let { project ->
        (context.applicationContext as? com.wangzan101.ultronpro.UltronProApp)?.projectEnv?.let { store ->
            ProjectEnvDialog(project, store, onDismiss = { envProject = null })
        }
    }
    confirmingProject?.let { (project, impact) ->
        DeleteProjectDialog(
            project = project,
            impact = impact,
            onConfirm = {
                confirmingProject = null
                vm.deleteProject(project.id)
            },
            onDismiss = { confirmingProject = null },
        )
    }
    renaming?.let { item ->
        RenameConversationDialog(
            item.title,
            onSave = { t ->
                renaming = null
                item.id?.let { vm.renameConversation(it, t) }
            },
            onDismiss = { renaming = null },
        )
    }
    confirming?.let { (item, impact) ->
        DeleteConversationDialog(
            item.title, impact,
            onConfirm = {
                confirming = null
                item.id?.let(vm::deleteConversation)
            },
            onDismiss = { confirming = null },
        )
    }
    confirmingMany?.let { ids ->
        // You have to write in the window how many jobs you want to stop, how many timed jobs you want to keep; you can count once when you open it
        val impacts = remember(ids) { ids.map(vm::deleteImpact) }
        DeleteManyConversationsDialog(
            count = ids.size,
            runningTasks = impacts.count { it.runningTask },
            schedules = impacts.sumOf { it.schedules },
            keptChildren = impacts.sumOf { it.keptChildren },
            onConfirm = {
                confirmingMany = null
                exitSelection()
                vm.deleteConversations(ids)
            },
            onDismiss = { confirmingMany = null },
        )
    }
    exporting?.let { item ->
        item.id?.let { id -> ExportConversationDialog(id, item.title, onDismiss = { exporting = null }) }
    }
}
}

private data class DrawerConversationAction(
    val item: DrawerConversation,
    val bounds: Rect,
    val search: SearchOutcome?,
)
