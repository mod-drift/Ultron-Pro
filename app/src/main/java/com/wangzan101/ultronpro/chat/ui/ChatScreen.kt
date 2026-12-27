package com.wangzan101.ultronpro.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.scrollBy
import com.wangzan101.ultronpro.export.ExportConversationDialog
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.ui.components.GlassSurface
import com.wangzan101.ultronpro.voicecall.ui.CallRecordsSheet
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.settings.TaskTemplate
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.PageBackground
import com.wangzan101.ultronpro.ui.components.ScrollToBottomButton
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.wangzan101.ultronpro.ui.components.scrollListToBottom
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.WordmarkWeight
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.VoiceSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.files.ui.DeviceFileBrowser
import com.wangzan101.ultronpro.settings.ui.PhoneSetupLine
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.task.ui.RecommendedTaskDialog
import com.wangzan101.ultronpro.task.ui.TaskFillDialog
import com.wangzan101.ultronpro.ui.LocalAdaptiveLayout
import com.wangzan101.ultronpro.voice.ui.voiceDim

/**
 * Conversation page: Top bar (open sidebar on the left, middle conversation title and what you are doing now, new conversation on the right), dialogue scrolls between the top bar and the glass input bar.
 * In progress means one line of status plus one vertical line step, without cards inserted; When you want to handle it, stop at the current step, with a blank card below; After completion, the process is completed on a single line, and the answer is placed directly in the background.
 * The agent's virtual screen is covered by a floating window ([AgentPip]) over the dialogue, which does not occupy the layout.
 */
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    check: Prerequisites.Check,
    frames: StateFlow<Bitmap?>,
    webOpen: StateFlow<Boolean>,
    /** Entry point for direct window operation (click/slide/return injected into virtual screen); Screen not built or null at task end. */
    pipInput: StateFlow<com.wangzan101.ultronpro.cap.phone.display.PipInput?> = MutableStateFlow(null),
    /** At this moment, there is a virtual screen (or webpage) task: the front desk sends a small window to the scene when there is a screen. */
    screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** The target app's voice in the small window has been restored by the user: the sound button shows "Mute," otherwise it "Restore Sound." */
    pipSoundOn: StateFlow<Boolean> = MutableStateFlow(false),
    reduceMotion: Boolean,
    /** Top left menu: Open the sidebar. */
    onOpenDrawer: () -> Unit,
    /** The "Go to settings" prompt in the blocked prompt. */
    openSettings: () -> Unit,
    /** In the usage panel, select "View Token Usage": Go to the Token usage page in the settings. */
    openUsage: () -> Unit = {},
    /** "+" panel under "Browser": Open the built-in browser. */
    onOpenBrowser: () -> Unit = {},
    openRun: (String) -> Unit = {},
    /** If the task requires a phone but the phone isn't ready to operate: place a line below that Q&A round to set it (if it doesn't match the specific round, it's placed at the end). */
    phoneSetupNeed: com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupPrompt.Need? = null,
    openPhoneSetup: () -> Unit = {},
    /** Hold down the input bar to start a conversation from here; Only type when null. */
    voice: VoiceSource? = null,
    /** In the 'Still unable to input voice' option, select 'Go'. */
    openSpeechModel: () -> Unit = {},
    /** In the "Voice input not yet available" section, select "Download offline voice pack." */
    openVoicePacks: () -> Unit = {},
    /** Words not yet sent in the input box are prefilled by "Teach ULTRON-PRO" and will not start automatically. */
    onOpenTeach: (String) -> Unit = {},
    /** Homepage recommended tasks. The copy saved on the device when not transferred; Test passing in separate storage to avoid changing user data. */
    recommendations: RecommendedTaskStore? = null,
    /** "Manage Personality" in the personality selector: Open the personality page in Settings. */
    onOpenPersonas: () -> Unit = {},
    /** Input bar's handset button: Enter voice call; Does not display when null (normally resident; when unavailable, access page guidance is used). */
    onVoiceCall: (() -> Unit)? = null,
    /** The front desk sends a "View Detailed Process": Open the current run, and if it can't find it, open its dialog (the stage decides which run to recognize). */
    openDeskRun: (taskId: String, phase: com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase) -> Unit = { _, _ -> },
    /** In the top right corner ... "Call Settings". */
    openCallSettings: () -> Unit = {},
    /** Toggle reading every completed answer aloud. */
    onAutoRead: ((Boolean) -> Unit)? = null,
    /** Override per-message read-aloud action (defaults to [ChatViewModel.speak]). */
    onRead: ((String) -> Unit)? = null,
) {
    val recommendationStore = recommendations
        ?: (LocalContext.current.applicationContext as? UltronProApp)?.recommendedTasks
    val appContext = LocalContext.current.applicationContext
    val recommendedTasksFlow = remember(recommendationStore) {
        recommendationStore?.also {
            it.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(appContext) })
        }?.tasks
            ?: MutableStateFlow<List<RecommendedTask>>(emptyList())
    }
    val recommendedTasks by recommendedTasksFlow.collectAsState()
    val ui by vm.ui.collectAsState()
    val canSpeak by vm.canSpeak.collectAsState()
    val autoRead by vm.autoRead.collectAsState()
    val reading by vm.reading.collectAsState()
    val showAutoRead = canSpeak && onAutoRead != null
    val projects by vm.projects.collectAsState()
    val currentProject = remember(projects, ui.projectId) { ui.projectId?.let { pid -> projects.firstOrNull { it.id == pid } } }
    var deviceBrowserConversation by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.conversationId, deviceBrowserConversation) {
        if (deviceBrowserConversation != null && deviceBrowserConversation != vm.ui.value.conversationId) deviceBrowserConversation = null
    }
    deviceBrowserConversation?.takeIf { it == ui.conversationId }?.let { id ->
        DeviceFileBrowser(vm, id, ui.attachments.size) { deviceBrowserConversation = null }
    }
    val pendingJump by vm.jump.collectAsState()
    val callLog by remember(ui.conversationId) { vm.calls(ui.conversationId) }.collectAsState(emptyList())
    val calls = remember(ui.exchanges, callLog) { callMarks(ui.exchanges, callLog) }
    val others by vm.otherRunning.collectAsState()
    val keptAny by vm.keptPage.collectAsState()
    // Just focus on the page left by this conversation
    val kept = keptAny?.takeIf { it.conversationId == ui.conversationId }
    val live by frames.collectAsState()
    val webLive by webOpen.collectAsState()
    val pipInputLive by pipInput.collectAsState()
    // Once the task ends, the virtual screen is released; When finished, the window stays for a few seconds and checks to continue displaying the last frame
    var lastFrame by remember { mutableStateOf<Bitmap?>(null) }
    var lastFrameWasWeb by remember { mutableStateOf(false) }
    LaunchedEffect(live, webLive, ui.pip.mode) {
        live?.let {
            lastFrame = it
            if (webLive) lastFrameWasWeb = true
            else if (ui.pip.mode != PipMode.Done) lastFrameWasWeb = false
        }
    }
    val frame = live ?: lastFrame.takeIf { ui.pip.visible && ui.pip.mode == PipMode.Done }
    val webContent = if (ui.pip.mode == PipMode.Done) lastFrameWasWeb else webLive
    // When the front desk handles conversations without tasks, the small window sends out tasks: among the tasks you need to handle or that have images, prioritize those you need to handle, then select the most recent ones;
    // Let the service display it, and the screen will change accordingly. Zoom in and close on the page, separate by task; More than one item, the small window when applying for it is written on which one it is
    val screenTasks by screens.collectAsState()
    val deskPip = if (ui.pip.visible) null else ui.deskTasks
        .filter { (it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.NeedsYou) && it.taskId in screenTasks }
        .sortedWith(compareBy<DeskTaskView> { if (it.state == DeskTaskPhase.NeedsYou) 0 else 1 }.thenByDescending { it.updatedAt })
        .firstOrNull()
    LaunchedEffect(deskPip?.taskId) { deskPip?.let { vm.showDeskScreen(it.taskId) } }
    var deskPipExpanded by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var deskPipClosed by remember(ui.conversationId) { mutableStateOf(emptySet<String>()) }
    val pip = deskPip?.let {
        PipUi(
            visible = true, mode = if (it.state == DeskTaskPhase.NeedsYou) PipMode.NeedsYou else PipMode.Running,
            expanded = deskPipExpanded == it.taskId && it.taskId !in deskPipClosed, closed = it.taskId in deskPipClosed,
        )
    } ?: ui.pip
    val pipLabel = deskPip?.title?.takeIf { trayOrder(ui.deskTasks).size > 1 }
    // Saving Android status of registration text; The full session draft is usually managed by the ViewModel within the process.
    rememberSaveable(vm, saver = androidx.compose.runtime.saveable.listSaver(
        save = { model: ChatViewModel -> model.saveDraftTexts() },
        restore = { saved -> vm.also { it.restoreDraftTexts(saved) } },
    )) { vm }
    val input = ui.input
    // Recommended tasks can be directly filled in blank input boxes; If content already exists, confirm first; do not replace the draft due to accidental touches.
    var pendingExample by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var showUsage by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showRecords by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showTasks by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showExport by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    // When the panel is open, selecting a photo will elevate the homepage draft to a dialogue (ID changed from null to a new value), so it is not bound to the conversation ID; When switching conversations, users usually close first
    var showPlus by rememberSaveable { mutableStateOf(false) }
    var showMainModel by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showThinking by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var saveTaskPrompt by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskPrompt by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskTitle by rememberSaveable(ui.conversationId) { mutableStateOf("") }
    val fillDraft: (String) -> Unit = { prompt ->
        if (vm.ui.value.input.isEmpty()) vm.input(prompt) else pendingExample = prompt
    }
    val pickTask: (RecommendedTask) -> Unit = { task ->
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) {
            fillTaskTitle = task.title
            fillTaskPrompt = task.prompt
        } else fillDraft(task.prompt)
    }
    var branchFileNotice by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voiceHolding by remember { mutableStateOf(false) }
    var editRequest by remember { mutableIntStateOf(0) }
    var composerHeight by rememberSaveable { mutableIntStateOf(0) }
    // Is the input box focused: an example of an empty dialogue synchronized with it (no need to wait to receive keyboard animations)
    var composerFocused by remember { mutableStateOf(false) }
    var topHeight by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Briefly highlight the target row when jumping from a search or file library; A new jump with a new serial will reclock.
    var jumpHighlight by remember { mutableStateOf<ChatJump?>(null) }
    LaunchedEffect(jumpHighlight) {
        val active = jumpHighlight ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (jumpHighlight == active) jumpHighlight = null
    }

    var confirmEditSave by remember(ui.conversationId) { mutableStateOf(false) }
    var confirmResendTurn by remember(ui.conversationId) { mutableStateOf<Int?>(null) }
    androidx.activity.compose.BackHandler(enabled = ui.editing != null && !confirmEditSave) { vm.cancelEditMessage() }
    var cardFlash by remember { mutableStateOf<CardFlash?>(null) }
    LaunchedEffect(cardFlash) {
        val active = cardFlash ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (cardFlash == active) cardFlash = null
    }

    // Only when originally following the latest news would they continue to follow. This state is saved across pages along with the list location.
    var followingTail by rememberSaveable { mutableStateOf(true) }
    var scrollingToBottom by remember(ui.conversationId) { mutableStateOf(false) }
    var scrollToBottomJob by remember(ui.conversationId) { mutableStateOf<Job?>(null) }
    var previousScrollMarker by rememberSaveable { mutableStateOf<String?>(null) }
    var previousConversation by rememberSaveable { mutableStateOf<String?>(null) }
    val tailThresholdPx = with(density) { 240.dp.roundToPx() }
    LaunchedEffect(listState, tailThresholdPx) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress to listState.nearTail(tailThresholdPx) }.collect { (scrolling, nearTail) ->
            if (!scrollingToBottom && (scrolling || wasScrolling)) followingTail = nearTail
            wasScrolling = scrolling
        }
    }

    // When returning to chat, the same content does not re-scroll; New progress only rolls when following the end.
    // The target line is calculated directly from the current UI state: layoutInfo or the measurement result from the previous frame; after sending, it is read immediately and rolls to the end of the old frame.
    val last = ui.exchanges.lastOrNull()
    val setupRow = phoneSetupRow(phoneSetupNeed, ui.conversationId, ui.exchanges)
    // Everything sent out by the front desk is hung on a card below the round it initiates; The items you can't find that round and are waiting for you right now: one question card at the end of each conversation
    val desk = remember(ui.exchanges, ui.deskTasks) { DeskCards.of(ui.exchanges, ui.deskTasks) }
    // The first item to start without going through the front desk is the title on the card with a dialogue (the title is after the start, so if you do an extra step or the status changes, read it again)
    val lastTurn = ui.exchanges.lastOrNull()
    val conversationTitle by produceState<String?>(null, ui.conversationId, ui.exchanges.size, lastTurn?.steps?.size, lastTurn?.status?.javaClass) {
        value = ui.conversationId?.let { id -> vm.deskTaskTitles(listOf(id))[id] }
    }
    val needs = ui.deskTasks.filter { it.need != null && it.taskId !in desk.carded }.map { it.taskId }
    val rowCount = chatItemCount(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk)
    // The row currently visible between the top bar and the input bar; When the task card is not inside, a line of prompts appears above the input bar
    val visibleMarginPx = with(density) { 32.dp.roundToPx() }
    val visibleKeys by remember(listState, visibleMarginPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val top = info.viewportStartOffset + info.beforeContentPadding + visibleMarginPx
            val bottom = info.viewportEndOffset - info.afterContentPadding - visibleMarginPx
            info.visibleItemsInfo.filter { it.offset + it.size > top && it.offset < bottom }.mapNotNullTo(HashSet()) { it.key as? String }
        }
    }
    val deskHidden = ui.deskTasks.filter { it.inProgress && deskCardKey(it.taskId) !in visibleKeys && needCardKey(it.taskId) !in visibleKeys }
    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val showScrollToBottom = ui.exchanges.isNotEmpty() && !followingTail && canScrollForward
    val scrollMarker = "${ui.conversationId}:${ui.exchanges.size}:${last?.steps?.size}:${last?.steers?.size}:${last?.status?.hashCode()}:${ui.blocked?.hashCode()}" +
        ":${callLog.size}:${callLog.lastOrNull()?.endMs}"
    val jump = pendingJump?.takeIf { it.conversationId == ui.conversationId }
    // Highlight of the target line: only counts when the target is still in the current conversation.
    val highlightKey = cardFlash?.takeIf { it.conversationId == ui.conversationId }?.key ?: jumpHighlight
        ?.takeIf { it.conversationId == ui.conversationId }
        ?.let { chatTargetKey(ui.exchanges, it.target) }
    val openDeskTask: (String) -> Unit = { id ->
        val view = ui.deskTasks.firstOrNull { it.taskId == id }
        openDeskRun(id, view?.state ?: DeskTaskPhase.Done)
    }
    // Roll to a card from a task sent by the front desk (the last question card when starting the round cannot be found) and briefly highlight; Returns false if neither is present
    val jumpToTask: (String) -> Boolean = { taskId ->
        val key = if (taskId in desk.carded) deskCardKey(taskId) else needCardKey(taskId)
        val index = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk).indexOf(key)
        if (index < 0) false
        else {
            scrollToBottomJob?.cancel()
            followingTail = false
            // The card is parked about one-third of the way on the screen, not touching the top bar (the small screen in the upper right corner will block the card head's usage time and the "viewing process").
            val lower = -(listState.layoutInfo.viewportSize.height / 3)
            scope.launch { if (reduceMotion) listState.scrollToItem(index, lower) else listState.animateScrollToItem(index, lower) }
            cardFlash = CardFlash(ui.conversationId, key, System.nanoTime())
            true
        }
    }
    LaunchedEffect(scrollMarker, jump) {
        // Coming from search or file library: first scroll to the target message, don't follow the end of the message; When the goal is gone, it reverts to the original logic.
        if (jump != null) {
            val keys = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk)
            val index = chatTargetKey(ui.exchanges, jump.target)?.let(keys::indexOf) ?: -1
            if (index >= 0) {
                previousScrollMarker = scrollMarker
                previousConversation = ui.conversationId
                scrollToBottomJob?.cancel()
                followingTail = false
                listState.scrollToItem(index)
                jumpHighlight = jump
                vm.consumeJump(jump)
                return@LaunchedEffect
            }
            vm.consumeJump(jump)
        }
        if (previousScrollMarker == scrollMarker) return@LaunchedEffect
        val firstEntry = previousScrollMarker == null
        val changedConversation = previousConversation != ui.conversationId
        previousScrollMarker = scrollMarker
        previousConversation = ui.conversationId
        if (changedConversation) {
            scrollToBottomJob?.cancel()
            followingTail = true
        }
        if (!firstEntry && !changedConversation && !followingTail) return@LaunchedEffect
        if (rowCount > 0) {
            if (firstEntry || changedConversation || reduceMotion) listState.scrollToItem(rowCount - 1)
            else listState.animateScrollToItem(rowCount - 1)
        }
    }
    // Stream text growth follows the bottom; When users actively scroll upward, they do not pull back.
    LaunchedEffect(last?.draft?.length) {
        if (last?.draft.isNullOrEmpty() || !followingTail || listState.isScrollInProgress) return@LaunchedEffect
        val layout = listState.layoutInfo
        val end = layout.totalItemsCount - 1
        val draft = layout.visibleItemsInfo.firstOrNull { it.index == end } ?: return@LaunchedEffect
        val tailGap = draft.offset + draft.size - layout.viewportEndOffset
        if (tailGap > with(density) { 240.dp.roundToPx() }) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val offset = (draft.size - viewport + with(density) { 12.dp.roundToPx() }).coerceAtLeast(0)
        listState.scrollToItem(end, offset)
    }

    // Input bar raised (usually because the input method pops up, but it could also be attachments or multi-line input): Originally, when following the latest news, the conversation flow would push up the same distance,
    // The last line is still attached to the input field; The user remains motionless while scrolling upward. When you get shorter, the list will automatically retract.
    var lastComposerHeight by remember { mutableIntStateOf(composerHeight) }
    LaunchedEffect(composerHeight) {
        val grown = composerHeight - lastComposerHeight
        lastComposerHeight = composerHeight
        if (grown > 0 && followingTail && !listState.isScrollInProgress) listState.scrollBy(grown.toFloat())
    }

    val context = LocalContext.current

    val c = UltronProTheme.colors
    val haze = remember { HazeState() }
    /** The message you long-pressed; The menu is open (only clears after the closed animations are played). */
    var menu by remember(ui.conversationId) { mutableStateOf<MessageTarget?>(null) }
    var queueActions by remember(ui.conversationId) { mutableStateOf<com.wangzan101.ultronpro.task.QueuedFollowUp?>(null) }
    /** If you select the "Select Text" option, it switches back to the system's long-press to select; Clear it when switching dialogues. */
    var selecting by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    /** Menu progress: 0 means none, 1 means fully out; When the animation is off, it goes straight into place. */
    val lift = remember { Animatable(0f) }
    val adaptive = LocalAdaptiveLayout.current
    val screenDocked = LocalOperationScreenDocked.current
    LaunchedEffect(adaptive, ui.conversationId) {
        menu = null
        lift.snapTo(0f)
    }
    LaunchedEffect(menu) {
        if (menu != null) {
            if (reduceMotion) lift.snapTo(1f) else lift.animateTo(1f, tween(MENU_IN_MS, easing = UltronProMotion.Decelerate))
        }
    }
    LaunchedEffect(ui.pendingSharedDraft, ui.sharedDraft) {
        if (ui.pendingSharedDraft != null || ui.sharedDraft != null) {
            pendingExample = null
            fillTaskPrompt = null
            if (menu != null) {
                lift.snapTo(0f)
                menu = null
            }
        }
    }
    /** Hide menu: Play the animation that appears in reverse once, then clear it after playing; [then] Done on the spot. */
    fun closeMenu(conversationId: String? = ui.conversationId, then: () -> Unit = {}) {
        val closing = menu
        if (vm.ui.value.conversationId != conversationId) {
            if (menu === closing) menu = null
            return
        }
        then()
        scope.launch {
            if (reduceMotion) lift.snapTo(0f) else lift.animateTo(0f, tween(MENU_OUT_MS, easing = UltronProMotion.Decelerate))
            if (vm.ui.value.conversationId == conversationId && menu === closing) menu = null
        }
    }
    val menuHost = remember(vm, ui.conversationId, selecting) {
        val hostConversationId = ui.conversationId
        MessageMenuHost(selecting, vm::quote, open = { target ->
            if (vm.ui.value.conversationId == hostConversationId) menu = target
        }, quoteSelection = { from, text ->
            if (vm.ui.value.conversationId == hostConversationId) {
                selecting = null
                vm.addAnnotated(from, text)
            }
        })
    }
    val menuOpen = menu != null
    /** Empty Dialogue: Only greetings and recommendation cards; the left and right messages list circles are left blank, and the cards align themselves with the input bar. */
    val emptyConversation = ui.exchanges.isEmpty() && ui.blocked == null && calls.isEmpty()
    PageBackground {
        CompositionLocalProvider(
            LocalMessageMenu provides menuHost,
            LocalResendEditedTurn provides { idx -> if (vm.editableTurn("u$idx") != null) confirmResendTurn = idx },
        ) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("chat-list").behindMenu(menuOpen) { lift.value }.voiceDim(voiceHolding, reduceMotion).hazeSource(haze),
                state = listState,
                contentPadding = with(density) {
                    PaddingValues(
                        start = if (emptyConversation) 0.dp else 16.dp, end = if (emptyConversation) 0.dp else 16.dp,
                                        top = topHeight.toDp() + 4.dp, bottom = composerHeight.toDp() + if (emptyConversation) 0.dp else 12.dp,
                    )
                },
            ) {
                if (emptyConversation) {
                    item("empty") {
                        EmptyState(ui.conversationId, Modifier.fillParentMaxHeight(), reduceMotion = reduceMotion, fieldFocused = composerFocused, onPick = pickTask)
                    }
                }
                ui.exchanges.forEachIndexed { i, ex ->
                    callMarkRows(calls.before(i), highlightKey, reduceMotion)
                    timeMarkAt(ui.exchanges, i, calls)?.let { at -> item(timeMarkKey(i)) { TimeMarkLine(at, timeMarkKey(i)) } }
                    exchange(
                        i, ex, ui.conversationId, ui.takeoverStage, vm, reduceMotion, openRun, kept,
                        highlightKey = highlightKey,
                        gapAbove = turnGapAbove(ui.exchanges, i),
                        deskCards = desk.at(i),
                        onTaskDetail = openDeskTask,
                        taskTitle = if (ex.deskReply == null) directTitle(ui.exchanges, i, conversationTitle) else "",
                        via = viaShown(ui.exchanges, i),
                    )
                    // "Go to Settings" is added after the round where you find your phone isn't ready; If you can't match the specific rotation (below), it will be listed last as usual
                    if (setupRow == i) item("ps$i") { PhoneSetupLine(openPhoneSetup) }
                }
                callMarkRows(calls.tail, highlightKey, reduceMotion)
                deskNeedRows(ui.deskTasks.filter { it.taskId !in desk.carded }, highlightKey, reduceMotion, vm::answerDeskTask, vm::cancelDeskTask, vm)
                if (setupRow == -1) item("phone-setup") { PhoneSetupLine(openPhoneSetup) }
                ui.blocked?.let { problems ->
                    item("blocked") {
                        NeedCard(
                            stringResource(R.string.chat_cannot_start),
                            stringResource(R.string.chat_missing, problems.joinToString(stringResource(R.string.list_sep)) { StatusCopy.banner(it).title }),
                        ) {
                            CardButton(stringResource(R.string.ok_got_it), onClick = vm::dismissBlocked)
                            CardButton(stringResource(R.string.chat_go_settings), primary = true, onClick = { vm.dismissBlocked(); openSettings() })
                        }
                    }
                }
            }
        }

        // Behind the status bar and top bar, the page fades from the background color to transparent: the content scrolling up is not stacked with time or battery level
        val topFade = UltronProTheme.colors.bg.let { bg -> remember(bg) { Brush.verticalGradient(0f to bg, 0.4f to bg, 1f to bg.copy(alpha = 0f)) } }
        Column(Modifier.behindMenu(menuOpen) { lift.value }.background(topFade).onSizeChanged { topHeight = it.height }) {
            // Three floating glass panels: left group (menu, new dialogue) / title / right group (calls, more), without laying a full strip
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
                // Center the entire line of the title without crowding the sides
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    // There is a glass panel on each side, and several icons in the group share this base: Menu + New Conversation on the left, Calls + More on the right
                    GlassSurface(haze = haze, modifier = Modifier.align(Alignment.CenterStart), shape = TopBarShape) {
                        Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            // Other dialogues also have tasks running (when parallel): there's a small dot in the top right corner of the menu, which you can switch to in the sidebar under 'In Progress'
                            if (!adaptive.hasNavigation || screenDocked) {
                                TopBarIcon(UltronProIcons.Menu, stringResource(R.string.chat_menu), "chat-menu", badge = others.isNotEmpty(), onClick = onOpenDrawer)
                            }
                            TopBarIcon(UltronProIcons.New, stringResource(R.string.chat_new), "chat-new") { vm.newConversation() }
                        }
                    }
                    GlassSurface(haze = haze, modifier = Modifier.align(Alignment.Center), shape = TopBarShape) {
                        Row(Modifier.clip(TopBarShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.chat_usage_title)) { showUsage = true }
                            .testTag("chat-usage-title").height(UltronProSize.IconButton + 4.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(ChatCopy.APP_TITLE, style = UltronProType.Title.copy(fontWeight = WordmarkWeight), color = c.ink, maxLines = 1)
                        }
                    }
                    GlassSurface(haze = haze, modifier = Modifier.align(Alignment.CenterEnd), shape = TopBarShape) {
                        Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            // Voice calls cover the entire conversation, with the entry point placed in the top bar and not squeezed into the input box
                            if (onVoiceCall != null) {
                                TopBarIcon(UltronProIcons.Wave, stringResource(R.string.voicecall_menu), "chat-call", onClick = onVoiceCall)
                            }
                            ChatMoreMenu(
                                haze,
                                onRecords = { showRecords = true },
                                onTasks = { showTasks = true },
                                onCallSettings = openCallSettings,
                                onExport = { showExport = true }.takeIf { ui.conversationId != null && ui.exchanges.isNotEmpty() },
                                bare = true,
                                showAutoRead = showAutoRead,
                                autoRead = autoRead,
                                onAutoRead = onAutoRead?.let { toggle -> { toggle(!autoRead) } },
                            )
                        }
                    }
                }
                if (currentProject != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        GlassSurface(haze = haze, modifier = Modifier.testTag("chat-project-pill")) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(UltronProIcons.Folder, stringResource(R.string.chat_project_shared), Modifier.size(12.dp), tint = c.ink2)
                                Text(currentProject.name, style = UltronProType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        Composer(
            Modifier.align(Alignment.BottomCenter).behindMenu(menuOpen) { lift.value }.onSizeChanged { composerHeight = it.height },
            haze = haze,
            text = input,
            draftKey = ui.conversationId,
            onText = vm::input,
            mode = ui.composer,
            hasHistory = ui.exchanges.isNotEmpty(),
            onSend = { vm.submitComposer(check) { confirmEditSave = true } },
            onStop = vm::stopAll,
            working = ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working },
            queued = ui.queued,
            onQueueActions = { queueActions = it },
            onCancelQueued = { id ->
                if (!vm.cancelQueued(id)) Toast.makeText(context, context.getString(R.string.follow_up_already_started), Toast.LENGTH_SHORT).show()
            },
            onEditQueued = { id -> vm.editQueued(id)?.let { editRequest++ } },
            onStartQueued = vm::startQueued,
            // "+" All phones have it: When the operating environment is not supported, the panel only shows no pictures or files
            onPlus = {
                focusManager.clearFocus()
                keyboardController?.hide()
                showPlus = true
            },
            // When connected to the front end, attachments can be added at any time; If you don't pick up the front end, the attachment follows a task that starts immediately, and you can't add this conversation while running the task yourself (see [ChatSession.canAttach])
            attachBlocked = ui.attachEnabled && !ui.importing && vm.deskFor(ui.conversationId) == null && ui.composer != ComposerMode.Idle,
            attachments = ui.attachments,
            importing = ui.importing,
            rejected = ui.rejectedAttachments,
            overLimit = ui.overLimit,
            reduceMotion = reduceMotion,
            onRemove = vm::removeAttachment,
            onDismissRejected = vm::dismissRejected,
            onFieldFocusChanged = { composerFocused = it },
            quote = ui.quote,
            onRemoveQuote = vm::removeQuote,
            onNoteQuote = vm::updateNote,
            editing = ui.editing,
            onCancelEdit = { confirmEditSave = false; vm.cancelEditMessage() },
            mainModel = ui.mainModel,
            onMainModel = { showMainModel = true },
            onResetMainModel = { vm.chooseMainModel(null) },
            voice = voice,
            // Words spoken follow existing words; Tasks are queued as supplementary messages while running
            onVoiceText = { vm.input(HoldToTalk.join(vm.ui.value.input, it)) },
            onVoiceSend = { spoken -> vm.submitComposer(check, spoken) { confirmEditSave = true } },
            onPickSpeech = openSpeechModel,
            onOpenVoicePacks = openVoicePacks,
            steerTarget = null,
            onVoiceHolding = { voiceHolding = it },
            editRequest = editRequest,
            deskHidden = deskHidden,
            onTaskOpen = { if (!jumpToTask(it)) openDeskTask(it) },
        )

        val composerBottomDp = with(density) { composerHeight.toDp() }
        if (reading) {
            val stopLabel = stringResource(R.string.chat_stop_reading)
            GlassSurface(
                haze = haze,
                shape = TopBarShape,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .behindMenu(menuOpen) { lift.value }
                    .voiceDim(voiceHolding, reduceMotion)
                    .padding(bottom = composerBottomDp + 8.dp),
            ) {
                Row(
                    Modifier
                        .clip(TopBarShape)
                        .clickable(role = Role.Button, onClickLabel = stopLabel) { vm.stopSpeaking() }
                        .testTag("chat-stop-reading")
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(UltronProIcons.Stop, stopLabel, Modifier.size(16.dp), tint = c.accent)
                    Text(stringResource(R.string.voice_playing), style = UltronProType.Caption, color = c.ink, maxLines = 1)
                    Text(stringResource(R.string.chat_audio_stop), style = UltronProType.Caption, color = c.accent, maxLines = 1)
                }
            }
        }
        ScrollToBottomButton(
            visible = showScrollToBottom,
            onClick = {
                if (rowCount <= 0) return@ScrollToBottomButton
                scrollToBottomJob?.cancel()
                followingTail = true
                scrollToBottomJob = scope.launch {
                    scrollingToBottom = true
                    try {
                        scrollListToBottom(listState, density, reduceMotion)
                        followingTail = listState.nearTail(tailThresholdPx)
                    } finally {
                        scrollingToBottom = false
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .behindMenu(menuOpen) { lift.value }
                .voiceDim(voiceHolding, reduceMotion)
                .padding(bottom = composerBottomDp + if (reading) 56.dp else 8.dp),
            haze = haze,
            reduceMotion = reduceMotion,
        )

        if (showMainModel) {
            MainModelSheet(
                ui = ui.mainModel,
                onPick = vm::chooseMainModel,
                onMore = openSettings,
                onDismiss = { showMainModel = false },
            )
        }
        if (showThinking) {
            ThinkingLevelDialog(ui = ui.mainModel, onPick = vm::chooseReasoningEffort, onDismiss = { showThinking = false })
        }
        if (showPlus) {
            ChatPlusSheet(
                selected = ui.attachments,
                canAttach = ui.attachEnabled,
                mainModel = ui.mainModel,
                onMainModel = { showPlus = false; showMainModel = true },
                onThinking = { showPlus = false; showThinking = true },
                onDismiss = { showPlus = false },
                onPicked = { uris ->
                    vm.attach(uris, ui.conversationId)
                    showPlus = false
                },
                onToggle = vm::toggleAttachment,
                onFull = { Toast.makeText(context, AttachCopy.FULL, Toast.LENGTH_SHORT).show() },
                onDeviceFiles = {
                    showPlus = false
                    deviceBrowserConversation = vm.libraryTargetConversation()
                },
                onPaste = {
                    val pasted = readClipboardText(context)
                    if (pasted.isNullOrBlank()) {
                        Toast.makeText(context, context.getString(R.string.plus_clipboard_empty), Toast.LENGTH_SHORT).show()
                    } else {
                        showPlus = false
                        val now = vm.ui.value.input
                        vm.input(if (now.isEmpty()) pasted else now.trimEnd() + "\n" + pasted)
                        editRequest++
                    }
                },
                onTeach = if (ui.composer == ComposerMode.Idle) ({
                    showPlus = false
                    onOpenTeach(vm.ui.value.input.trim())
                }) else null,
                tasks = recommendedTasks,
                onPickTask = { showPlus = false; pickTask(it) },
                onPickSkill = { skill ->
                    showPlus = false
                    val prefix = context.getString(R.string.plus_skill_directive, skill.display)
                    vm.input(prefix + vm.ui.value.input)
                    editRequest++
                },
            )
        }

        // The "Current Model" in the panel follows the selection saved in the main model entrance of this dialogue, which matches the next task for this dialogue
        if (showUsage) ConversationUsageSheet(ui.conversationId, onDismiss = { showUsage = false }, onOpenUsage = openUsage,
            mainOverride = ui.mainModel.override)
    if (showExport) {
        ui.conversationId?.let { id ->
            ExportConversationDialog(id, ChatCopy.title(ui.exchanges), onDismiss = { showExport = false })
        }
    }
    if (showRecords) {
        CallRecordsSheet(
            callLog, current = callLog.lastOrNull { it.endMs == null }?.id.orEmpty(),
            onPick = { call -> showRecords = false; ui.conversationId?.let { vm.openConversationAt(it, ChatTarget.Call(call)) } },
            onDismiss = { showRecords = false },
        )
    }
    if (showTasks) {
        val items = remember(ui.exchanges, ui.deskTasks) { deskTaskItems(ui.exchanges, ui.deskTasks) }
        val titles by produceState(emptyMap<String, String>(), items) { value = vm.deskTaskTitles(items.map { it.taskId }) }
        DeskTasksSheet(items, titles, onPick = { showTasks = false; openDeskTask(it.taskId) }, onDismiss = { showTasks = false })
    }

        if (!screenDocked) AgentPip(
            pip = pip,
            frame = frame,
            webContent = webContent,
            pipInput = pipInputLive,
            soundOn = pipSoundOn.collectAsState().value,
            reduceMotion = reduceMotion,
            topInset = topHeight.toFloat(),
            bottomInset = composerHeight.toFloat(),
            onExpand = { if (deskPip != null) deskPipExpanded = deskPip.taskId else vm.expandPip() },
            onCollapse = { if (deskPip != null) deskPipExpanded = null else vm.collapsePip() },
            // Close the small screen: until this quest ends, only the small button in the lower right corner remains; A hint of where else to watch
            onClose = {
                if (deskPip != null) {
                    deskPipClosed = deskPipClosed + deskPip.taskId
                    deskPipExpanded = null
                } else vm.closePip()
                Toast.makeText(context, context.getString(R.string.pip_closed_hint), Toast.LENGTH_SHORT).show()
            },
            onReopen = { if (deskPip != null) deskPipClosed = deskPipClosed - deskPip.taskId else vm.reopenPip() },
            onToggleSound = { if (deskPip != null) vm.togglePipSoundIn(deskPip.taskId) else vm.togglePipSound() },
            // When you need to process it, click the small window: Put it away, roll to the card you want to process. Tasks ULTRON-PRO is handling are sent to its problem card (if not, open its process log);
            // Your task card is in the final Q&A, and after it, there may only be a file card and the row to set up
            onAttention = {
                if (deskPip != null) {
                    deskPipExpanded = null
                    if (!jumpToTask(deskPip.taskId)) openDeskTask(deskPip.taskId)
                } else {
                    vm.attendPip()
                    val count = listState.layoutInfo.totalItemsCount
                    val after = (if (last?.files?.isNotEmpty() == true) 1 else 0) + (if (setupRow == ui.exchanges.lastIndex || setupRow == -1) 1 else 0)
                    val card = count - 1 - after
                    if (card >= 0) scope.launch { if (reduceMotion) listState.scrollToItem(card) else listState.animateScrollToItem(card) }
                }
            },
            label = pipLabel,
        )

        queueActions?.let { item ->
            ActionSheet(
                ChatCopy.plainTitle(item.text),
                buildList {
                    if (editableSteer(item.text)) add(SheetAction(stringResource(R.string.follow_up_edit)) {
                        vm.editQueued(item.id)?.let { editRequest++ }
                    })
                    add(SheetAction(stringResource(R.string.follow_up_cancel), destructive = true) {
                        if (!vm.cancelQueued(item.id)) Toast.makeText(context, context.getString(R.string.follow_up_already_started), Toast.LENGTH_SHORT).show()
                    })
                },
                onDismiss = { queueActions = null },
            )
        }

        // Long-press the message menu to cover the top: copy plain text; Place the reference above the input box; Select text and press the long press to select the text that switches back to the system;
        // A round that has already been answered can branch out from here
        menu?.let { m ->
            val menuConversation = ui.conversationId
            fun missingHistoryDetails() = vm.branchCopy.value?.missingHistoryFiles.orEmpty().map { name ->
                context.getString(R.string.chat_retry_missing, name)
            }
            val pending = withdrawableSteer(ui.exchanges, m.key)
            val canEdit = input.isBlank() && ui.quote == null && ui.attachments.isEmpty() && !ui.importing
            val branchTurn = vm.branchTurn(m.key)
            val retryTurn = vm.retryTurn(m.key)
            val editableUser = vm.editableTurn(m.key)
            MessageMenu(
                m, progress = { lift.value },
                onSaveTask = if (recommendationStore != null && m.from == QuoteMessage.From.You && m.text.isNotBlank()) ({
                    closeMenu(menuConversation) { saveTaskPrompt = m.text }
                }) else null,
                onCopy = { closeMenu(menuConversation) { copyMessage(context, m.text) } },
                onRead = if (canSpeak && m.text.isNotBlank()) ({ closeMenu(menuConversation) { (onRead ?: vm::speak)(m.text) } }) else null,
                onQuote = { closeMenu(menuConversation) { menuHost.quote(m.from, m.text) } },
                onSelect = {
                    closeMenu(menuConversation) {
                        selecting = m.key
                        Toast.makeText(context, context.getString(R.string.chat_select_hint), Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { closeMenu(menuConversation) },
                onBranch = branchTurn?.let { turn -> {
                    closeMenu(menuConversation) {
                        scope.launch {
                            val id = vm.branchFrom(turn)
                            val copy = vm.branchCopy.value
                            val missing = missingHistoryDetails()
                            if (id != null && missing.isNotEmpty() && vm.ui.value.conversationId == id) {
                                branchFileNotice = id to missing.joinToString("\n")
                            } else {
                                val message = when {
                                    id == null -> R.string.chat_branch_failed
                                    copy?.truncated == true || missing.isNotEmpty() -> R.string.chat_branch_attachments_skipped
                                    else -> R.string.chat_branch_done
                                }
                                Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
                            }
                            vm.clearBranchCopy()
                        }
                    }
                } },
                onBranchRetry = retryTurn?.let { turn -> {
                    closeMenu(menuConversation) {
                        scope.launch {
                            val result = vm.branchBefore(turn)
                            val missing = missingHistoryDetails()
                            val message = when {
                                result == null -> R.string.chat_branch_failed
                                result.needsReattach -> R.string.chat_branch_attachments_readd
                                vm.branchCopy.value?.truncated == true -> R.string.chat_branch_attachments_skipped
                                else -> R.string.chat_branch_done
                            }
                            if (result != null && (result.failures.isNotEmpty() || missing.isNotEmpty()) && vm.ui.value.conversationId == result.conversationId) {
                                val details = result.failures.map { failure ->
                                    val reason = when (failure.status) {
                                        com.wangzan101.ultronpro.chat.RetryAttachmentStatus.MISSING -> R.string.chat_retry_missing
                                        com.wangzan101.ultronpro.chat.RetryAttachmentStatus.OVER_LIMIT -> R.string.chat_retry_limit
                                        else -> R.string.chat_retry_failed
                                    }
                                    context.getString(reason, failure.path.substringAfterLast('/'))
                                }
                                val screenHint = if (result.screenNeedsReattach) listOf(context.getString(R.string.chat_branch_attachments_readd)) else emptyList()
                                branchFileNotice = result.conversationId to (missing + details + screenHint).joinToString("\n")
                            } else if (result == null || vm.ui.value.conversationId == result.conversationId) {
                                Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
                            }
                            vm.clearBranchCopy()
                        }
                    }
                } },
                onEdit = when {
                    pending != null && canEdit && editableSteer(pending.text) -> ({ closeMenu(menuConversation) {
                        vm.editSteer(pending.id)?.let { editRequest++ }
                    } })
                    pending == null && editableUser != null -> ({ closeMenu(menuConversation) {
                        if (vm.startEditMessage(editableUser)) editRequest++
                    } })
                    else -> null
                },
                onWithdraw = pending?.let { n -> ({ closeMenu(menuConversation) { vm.withdrawSteer(n.id) } }) },
            )
        }
    }

    branchFileNotice?.takeIf { it.first == ui.conversationId }?.let { (_, details) ->
        UltronProDialog(
            onDismissRequest = { branchFileNotice = null },
            title = { Text(stringResource(R.string.chat_branch_attachments_skipped)) },
            text = { Text(details) },
            confirmButton = { TextButton({ branchFileNotice = null }) { Text(stringResource(R.string.ok_got_it)) } },
        )
    }

    if (confirmEditSave) ui.editing?.let { editing ->
        UltronProDialog(
            onDismissRequest = { confirmEditSave = false },
            title = { Text(stringResource(R.string.chat_edit_save_title)) },
            text = {
                Text(
                    stringResource(
                        if (editing.hasLaterTurns) R.string.chat_edit_resend_warning_later
                        else R.string.chat_edit_resend_warning_reply,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    confirmEditSave = false
                    vm.saveEditAndResend(check)
                }) { Text(stringResource(R.string.chat_edit_save_and_resend)) }
            },
            dismissButton = {
                TextButton({
                    confirmEditSave = false
                    vm.saveEditOnly()
                }) { Text(stringResource(R.string.chat_edit_save_only)) }
            },
        )
    }

    confirmResendTurn?.let { turnIndex ->
        val hasLater = turnIndex < ui.exchanges.lastIndex
        UltronProDialog(
            onDismissRequest = { confirmResendTurn = null },
            title = { Text(stringResource(R.string.chat_resend_edited_title)) },
            text = {
                Text(
                    stringResource(
                        if (hasLater) R.string.chat_edit_resend_warning_later
                        else R.string.chat_edit_resend_warning_reply,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    confirmResendTurn = null
                    vm.resendEditedTurn(turnIndex, check)
                }) { Text(stringResource(R.string.chat_edited_resend)) }
            },
            dismissButton = {
                TextButton({ confirmResendTurn = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    saveTaskPrompt?.let { prompt ->
        recommendationStore?.let { store ->
            RecommendedTaskDialog(store, initial = null, onDismiss = { saveTaskPrompt = null }, seedPrompt = prompt)
        }
    }

    fillTaskPrompt?.let { prompt ->
        TaskFillDialog(fillTaskTitle, prompt, onDismiss = { fillTaskPrompt = null }, onFill = { filled ->
            fillTaskPrompt = null
            fillDraft(filled)
        })
    }

    pendingExample?.let { example ->
        UltronProDialog(
            onDismissRequest = { pendingExample = null },
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.chat_example_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = { vm.input(example); pendingExample = null },
                    Modifier.testTag("confirm-replace-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = { TextButton({ pendingExample = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (ui.pendingSharedDraft != null) {
        UltronProDialog(
            onDismissRequest = vm::cancelPendingSharedDraft,
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.share_draft_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!vm.confirmPendingSharedDraft()) {
                            Toast.makeText(context, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                    Modifier.testTag("confirm-replace-shared-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = {
                TextButton(
                    onClick = vm::cancelPendingSharedDraft,
                    Modifier.testTag("cancel-replace-shared-draft"),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** The send key shares the same entry point as the "Release Send" button. First, enter the transcription, then process according to the editing status at the time of submission. */
internal fun ChatViewModel.submitComposer(check: Prerequisites.Check, spoken: String? = null, confirmEdit: () -> Unit) {
    if (spoken != null) input(HoldToTalk.join(ui.value.input, spoken))
    val current = ui.value
    val editing = current.editing
    when {
        editing == null -> send(current.input, check)
        sending.editBlocked() -> return
        !hasPendingEditChanges() -> saveEditOnly()
        editing.hasReply || editing.hasLaterTurns -> confirmEdit()
        else -> saveEditAndResend(check)
    }
}

/** The last item may be a long reply; just seeing its beginning does not mean the user is reading the end. */
private fun LazyListState.nearTail(thresholdPx: Int): Boolean {
    val layout = layoutInfo
    val end = layout.totalItemsCount - 1
    val tail = layout.visibleItemsInfo.firstOrNull { it.index == end } ?: return false
    return tail.offset + tail.size - layout.viewportEndOffset <= thresholdPx
}

// ---------- Empty Dialogue ----------

/** A brief highlight after jumping to a mission card: which dialogue, which line; [at] Reset the timing even for the same card when you dot on it. */
private data class CardFlash(val conversationId: String?, val key: String, val at: Long)
