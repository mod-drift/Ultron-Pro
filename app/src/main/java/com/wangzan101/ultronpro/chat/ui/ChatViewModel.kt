package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.chat.BranchCopyResult
import com.wangzan101.ultronpro.chat.BranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationSettings
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.chat.ProjectDeleteImpact
import com.wangzan101.ultronpro.chat.ProjectStore
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.chat.SharedDraftAttachment
import com.wangzan101.ultronpro.chat.SharedDraftStore
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.cap.sandbox.ImportResult
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryNote
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import com.wangzan101.ultronpro.memory.RunNotes
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.QueuedFollowUp
import com.wangzan101.ultronpro.task.QueuedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import com.wangzan101.ultronpro.chat.ui.ChatReduce.active
import com.wangzan101.ultronpro.chat.ui.ChatReduce.reduce
import com.wangzan101.ultronpro.chat.ui.ChatReduce.sizeLabel
import com.wangzan101.ultronpro.chat.ui.ChatReduce.where
import com.wangzan101.ultronpro.chat.ui.ChatReduce.withAttachments
import com.wangzan101.ultronpro.files.ui.LibraryAddPlan
import com.wangzan101.ultronpro.files.ui.LibraryAttachmentResult
import com.wangzan101.ultronpro.files.ui.LibraryFileHandle
import com.wangzan101.ultronpro.files.ui.LibraryMergeResult
import com.wangzan101.ultronpro.files.ui.LibraryStaged
import com.wangzan101.ultronpro.settings.ui.models.refresh
import com.wangzan101.ultronpro.ui.ToolLabels

/**
 * The status of the chat interface. The step list comes from what was actually done (activities) in the running event; if the progress row is the model step,
 * Only show status while waiting for model. When the input box is sent, it is handed over to the front desk of this session (see [DeskChatOps]), and the tasks sent by the front desk run in their respective sub-sessions.
 * Only one instance is used for the entire process, and the steps of the running task are still there when the interface is closed and reopened.
 */
class ChatViewModel(
    internal val scope: CoroutineScope,
    taskState: StateFlow<TaskState>,
    internal val takeoverStage: StateFlow<Takeover.Stage>,
    internal val actions: TaskActions,
    internal val store: ConversationStore,
    /** Replace the package name with the App display name (used to confirm the card). */
    internal val appLabel: (String) -> String = { it },
    /**
     * Whether the current task has a virtual screen. The screen is not created until you open the app for the first time. Tasks that have not been created on the screen (pure dialogue, answering without a mobile phone) do not produce picture-in-picture.
     * Questions and answers and confirmations are in the chat card.
     */
    internal val screenOpen: StateFlow<Boolean> = MutableStateFlow(false),
    /**
     * The running record number of the task that just ended, the service writes it before reporting the end; when the end status is received, it hangs on the question and answer.
     * The card contains "viewing" and then it's not changed to the one that's closed.
     */
    internal val endedRunId: StateFlow<String?> = MutableStateFlow(null),
    /**
     * The running record number of the task that is running in the conversation (it is available at the beginning of the task; it is null if it has not yet been assigned). Taken by conversation, same as [endedRunIds]
     * It's not about the "showing" of the service: it's probably something else in parallel. Hang it on while running, and the "run" can be opened on the spot.
     */
    internal val liveRunId: (conversationId: String) -> String? = { null },
    /** The running record number of the most recently completed task in each conversation; if given, take it according to the conversation where the card is located, not the one above (it only refers to the task being displayed). */
    internal val endedRunIds: StateFlow<Map<String, String?>>? = null,
    /** Tasks in service display: (dialogue, status), write both together; the interface recognizes the status according to the dialogue it brings, and the status of other dialogues does not come in. */
    internal val shownTask: StateFlow<Pair<String, TaskState>?> = MutableStateFlow(null),
    /** The dialog where the running or queued task is located. */
    internal val activeConversations: StateFlow<List<String>> = MutableStateFlow(emptyList()),
    /** The original words of the task that the dialogue is running; used when switching to and then displaying. */
    internal val runGoal: (String) -> String? = { null },
    /** The status of the task being run in this conversation (regardless of who is displayed by the service at the moment); after switching away, lean on it and continue to remember the steps of the question and answer. */
    internal val runState: (String) -> StateFlow<TaskState>? = { null },
    /** The task that the conversation is running has its own takeover progress; the question card of the main chat is used to draw the takeover button for a thing that is being done. */
    internal val runStage: (String) -> StateFlow<Takeover.Stage>? = { null },
    /** The initiator recorded in the running record (`RunOrigin` lower case name, if initiated on the mobile phone, it is null); press it on the dialog page to write the source above the bubble. Read on the IO thread. */
    internal val runOrigin: suspend (runId: String) -> String? = { null },
    /** Memory and skill tips added after the mission is completed, according to the run number. */
    internal val runNotes: StateFlow<Map<String, RunNotes>> = MutableStateFlow(emptyMap()),
    internal val learning: LearningActions? = null,
    /** The memory entries at this point (read from encrypted storage); the text and the "used" content of the hints are now taken from here and are not contained in the dialogue files. */
    internal val memoryItems: StateFlow<List<MemoryItem>> = MutableStateFlow(emptyList()),
    /** Whether the sandbox is ready. */
    internal val sandboxReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** File exported by the current task; cleared by the service when the task starts. */
    internal val sharedFiles: StateFlow<List<SharedFile>> = MutableStateFlow(emptyList()),
    /** Audio generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedAudios: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>> = MutableStateFlow(emptyList()),
    /** The graph generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedPhotos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>> = MutableStateFlow(emptyList()),
    /** The video generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedVideos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>> = MutableStateFlow(emptyList()),
    /** The mini-applications stored in the current task and the batches written to the mini-applications; cleared by the service when the task starts. */
    internal val generatedMiniApps: StateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>> = MutableStateFlow(emptyList()),
    /** Copies the selected file (content URI string) into inbox/ in the conversation workspace. */
    internal val importAttachments: suspend (conversationId: String, uris: List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
    /** Read out the name, size and whether it is a photo of the selected file (content URI string); the work of reading the disk is placed in the background thread by the caller. */
    internal val describeAttachments: suspend (uris: List<String>) -> List<PendingAttachment> = { uris -> uris.map { PendingAttachment(it, it.substringAfterLast('/'), 0L) } },
    /** The statement of the tool in the step line. */
    internal val toolLabels: ToolLabels = ToolLabels(),
    /** Display what the task actually did (the activity in the running event). */
    internal val activities: StateFlow<List<RunEvent.Activity>> = MutableStateFlow(emptyList()),
    /** Displays the interrupts received and whereabouts of the task in progress. */
    internal val steers: StateFlow<List<SteerNote>> = MutableStateFlow(emptyList()),
    /** When the call is waiting for the host to reply, the next sentence sent in the conversation is handed over to the call (returns true, and does not open the task and does not interrupt); if it is not waiting, it returns false. */
    internal val ownerAnswer: (conversationId: String, text: String) -> Boolean = { _, _ -> false },
    /** The queuing queue of the entire process; only the items in the current conversation that have not been taken away by the service are taken here. */
    private val followUps: StateFlow<List<QueuedFollowUp>> = MutableStateFlow(emptyList()),
    /** The number of times you are writing your account after you stop; the round below shows "what you're doing..." */
    internal val summarizing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** Clock (milliseconds) to calculate elapsed time. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** What happens if you delete a conversation (see `ConversationDeleter.impact`). */
    internal val deletionImpact: (String) -> DeleteImpact = { DeleteImpact(runningTask = false, schedules = 0) },
    /** Deletes a conversation and everything belonging to it (see `ConversationDeleter.delete`). */
    internal val removeConversation: suspend (String) -> Unit = {},
    /** The page that you left in the back of the office after the end of the mission (up to one page in the world); the dialogue page shows a line below the round from which it comes, with the top column saying "1 web pages are kept in the backstage". */
    val keptPage: StateFlow<KeptPage?> = MutableStateFlow(null),
    /** The first one, the one that was in the movie, was to shut down the page (the user ordered "Closed" on the line). */
    private val closeKept: () -> Unit = {},
    /** When branching, copy the inbox/(attachment) of the source conversation workspace and the generated audio, pictures, and videos (out/audio, out/images, out/video); without injection, only the round will be copied. */
    internal val branchWorkspace: BranchWorkspace? = null,
    /** Branch title: Add a localization suffix after the source title or the first sentence (truncated if too long); the default is as is. */
    internal val branchTitle: (String) -> String = { it },
    /** The system shares the persistence of drafts; the internal image file name becomes the content address of this App provider. */
    internal val sharedDrafts: SharedDraftStore? = null,
    internal val sharedDraftUri: (SharedDraftAttachment) -> String = { it.fileName },
    /** Where to read and write conversation records and copy branches. */
    internal val io: CoroutineContext = Dispatchers.IO,
    /** Do not open another task when learning from the user, nor record this sentence as having started. */
    internal val teaching: () -> Boolean = { false },
    internal val onTeachingBlocked: () -> Unit = {},
    /** Read an answer aloud; not done when no sound model is configured. */
    private val speakText: suspend (String) -> Unit = {},
    private val stopVoice: () -> Unit = {},
    private val voicePlayback: StateFlow<com.wangzan101.ultronpro.voice.VoicePlayback> =
        MutableStateFlow(com.wangzan101.ultronpro.voice.VoicePlayback.Idle),
    private val voiceReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** Each completed answer is automatically read aloud; default is off. */
    internal val autoRead: StateFlow<Boolean> = MutableStateFlow(false),
    /** Play a piece of audio in the workspace (conversation number, path); not done by default. */
    private val playAudio: suspend (String, String) -> Unit = { _, _ -> },
    /** Use the system player to open a video in the workspace (conversation number, path); not done by default. */
    private val playVideo: suspend (String, String) -> Unit = { _, _ -> },
    /** Get the first frame of a video in the workspace as the cover (conversation number, path); if not available, it will be null. */
    private val videoPosterLoader: suspend (String, String) -> android.graphics.Bitmap? = { _, _ -> null },
    private val voiceFailed: (String) -> Unit = {},
    /** Project grouping list and project deletion entry; when it is null, it will only be displayed as a normal conversation. */
    internal val projectStore: ProjectStore? = null,
    internal val projectDeletionImpact: (String) -> ProjectDeleteImpact = { ProjectDeleteImpact(0, 0, 0) },
    internal val removeProject: suspend (String) -> Unit = {},
    internal val workspaceResolver: WorkspaceResolver? = null,
    /** Read-only directory of the main model of the dialogue; model entry is not displayed when not injected (old test/preview). */
    internal val mainModels: MainModelCatalog? = null,
    /** Chat to the front desk: The typed words are handed over to the front desk of this conversation, and the assigned tasks are hung as cards; if they are not given (only in the test), the tasks will be started directly. */
    desk: DeskChatDeps? = null,
) {
    internal val session = ChatSession(this)
    internal val live = ChatLiveFollow(this, session)
    internal val chats = ChatConversationOps(this, session)
    internal val branching = ChatBranchOps(this, session)
    internal val attaching = ChatAttachmentOps(this, session)
    internal val drafting = ChatDraftOps(this, session)
    internal val sending = ChatSendOps(this, session)
    internal val noting = ChatNoteOps(this, session)
    internal val desking: ChatDesk? = desk?.let { ChatDesk(this, session, it) }
    internal val pendingReplyTitles: StateFlow<Map<String, String>> = desking?.pendingTitles ?: MutableStateFlow(emptyMap())

    /** Connect to the front desk of this conversation; null when the front desk is not connected, or this is a dialogue of a subtask sent by the front desk (still speak directly to the task, see [ChatDesk.handles]). */
    internal fun deskFor(conversationId: String?): ChatDesk? = desking?.takeIf { it.handles(conversationId) }
    private var autoReadKey by session::autoReadKey
    private val _ui = session._ui
    private val _jump = session._jump
    private val drafts = session.drafts
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private val _branchCopy = session._branchCopy
    private val _deleteBatch = session._deleteBatch

    /** Project grouping list; if it is empty or not injected, the project grouping will not be displayed. */
    val projects: StateFlow<List<Project>> = projectStore?.projects ?: MutableStateFlow(emptyList())
    private val _collapsedProjects = MutableStateFlow<Set<String>>(emptySet())
    val collapsedProjects: StateFlow<Set<String>> = _collapsedProjects.asStateFlow()

    fun toggleProjectCollapsed(projectId: String) {
        _collapsedProjects.update { if (projectId in it) it - projectId else it + projectId }
    }

    /** The user closes the page left in the background on the conversation page. */
    fun closeKeptPage() = closeKept()

    /** Talk state; answer the following "Read / Stop" by clicking on it. */
    val voice: StateFlow<com.wangzan101.ultronpro.voice.VoicePlayback> get() = voicePlayback

    /** Is there any available sound model? If not, the reading entrance will not be displayed. */
    val canSpeak: StateFlow<Boolean> get() = voiceReady

    fun speak(text: String) = launchPlayback { speakText(text) }

    private fun launchPlayback(play: suspend () -> Unit) {
        scope.launch {
            try {
                play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                voiceFailed(tr(R.string.task_error, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun stopSpeaking() = stopVoice()

    /** Play the audio generated in this round; read from the workspace of the task sub-session [owner] when reporting to the front desk. */
    fun playAudio(path: String, owner: String? = null) {
        val id = owner ?: _ui.value.conversationId ?: return
        launchPlayback { playAudio.invoke(id, path) }
    }

    /** Use the system player to open a video generated in this round; the file is in the workspace of the [owner] conversation (it is a task sub-session when reporting to the front desk), and null is the current conversation. */
    fun playVideo(path: String, owner: String? = null) {
        val id = owner ?: _ui.value.conversationId ?: return
        scope.launch { playVideo.invoke(id, path) }
    }

    /** The cover of the video card (first frame); if not available, returns null. */
    suspend fun loadVideoPoster(path: String, owner: String? = null): android.graphics.Bitmap? {
        val id = owner ?: _ui.value.conversationId ?: return null
        return videoPosterLoader(id, path)
    }

    val ui: StateFlow<ChatUi> = _ui.asStateFlow()
    val jump: StateFlow<ChatJump?> = _jump.asStateFlow()

    /** The selection of unmaterialized conversations is saved by the process-level [ConversationStore]; it is written to the side file only when the first sentence is accepted. */
    private val materializedMainChoices = mutableSetOf<String>()

    internal fun refreshMainModel() {
        val catalog = mainModels
        if (catalog == null) {
            _ui.update { it.copy(mainModel = MainModelUi()) }
            return
        }
        val id = _ui.value.conversationId
        val saved = when {
            store.hasPendingMainChoice(id) -> store.pendingMainChoice(id)
            id != null && (id in materializedMainChoices || store.exists(id)) -> runCatching { store.settings(id).main }.getOrNull()
            else -> null
        }
        val usable = catalog.usable(saved)
        val effort = when {
            store.hasPendingMainChoice(id) -> store.pendingSettings(id)?.effort
            id != null && (id in materializedMainChoices || store.exists(id)) -> runCatching { store.settings(id).effort }.getOrNull()
            else -> null
        }
        val global = catalog.globalLabel()
        val options = catalog.options()
        val model = MainModelUi(
            available = global != null || options.isNotEmpty() || usable != null,
            override = saved,
            label = if (saved != null && usable != null) catalog.label(usable) else global,
            group = usable?.let(catalog::isGroup) == true,
            fallback = saved != null && usable == null,
            globalLabel = global,
            options = options,
            effort = effort,
            globalEffort = catalog.globalReasoningEffort(),
            efforts = catalog.reasoningLevels(usable),
        )
        _ui.update { it.copy(mainModel = model) }
    }

    /** The selection only affects the next task; the executing task continues to use the model snapshot frozen at startup. */
    fun chooseMainModel(choice: ModelChoice?) {
        val catalog = mainModels ?: return
        if (choice != null && catalog.usable(choice) == null) return
        val id = _ui.value.conversationId
        updateSettings { it.copy(main = choice) }
    }

    /** The thinking gear of this dialogue main model; null follows the global setting. It also only affects the next mission. */
    fun chooseReasoningEffort(effort: String?) {
        if (mainModels == null) return
        updateSettings { it.copy(effort = effort) }
    }

    private fun updateSettings(change: (ConversationSettings) -> ConversationSettings) {
        val id = _ui.value.conversationId
        if (id != null && (id in materializedMainChoices || store.exists(id))) {
            if (!store.setSettings(id, change(store.settings(id)))) return
            store.clearPendingMainChoice(id)
        } else {
            store.setPendingSettings(id, change(store.pendingSettings(id) ?: ConversationSettings()))
        }
        refreshMainModel()
    }

    /** Read the valid choices at this moment when constructing the model at the front end; the first sentence choices that have not yet been placed are also included. */
    internal fun effectiveMainModelChoice(id: String?): ModelChoice? =
        if (store.hasPendingMainChoice(id)) store.pendingMainChoice(id)
        else id?.let { runCatching { store.settings(it).main }.getOrNull() }

    /** Bind the selection when the draft number is determined; move back to the null key after rejection by the front desk. */
    internal fun bindPendingMainModel(id: String) = store.movePendingMainChoice(null, id)

    internal fun unbindPendingMainModel(id: String) = store.movePendingMainChoice(id, null)

    internal fun flushPendingMainModel(id: String) {
        if (!store.hasPendingMainChoice(id)) return
        val pending = store.pendingSettings(id) ?: return
        if (store.setSettings(id, pending)) {
            store.clearPendingMainChoice(id)
            materializedMainChoices += id
        }
    }

    internal fun clearUnnumberedMainChoice() = store.clearPendingMainChoice(null)

    /** Drafts that have not yet sent the first sentence can also be retrieved from the sidebar; conversations that already have history will use the original title from the sidebar. */
    val draftConversations = combine(drafts, _ui) { saved, current ->
        val all = saved + listOfNotNull(current.conversationId?.let { it to current.draft() }).toMap()
        all.filterValues { it.hasContent }.map { (id, draft) ->
            ConversationSummary(id,
                ChatCopy.plainTitle(draft.input).takeIf { it.isNotBlank() }
                    ?: draft.attachments.firstOrNull()?.name ?: tr(R.string.chat_new), 0L,
                projectId = session.projectFor(id) ?: draft.projectId)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val deleted: StateFlow<Set<String>> = _deleted.asStateFlow()
    val branchCopy: StateFlow<BranchCopyResult?> = _branchCopy.asStateFlow()

    /**
     * A dialog shown to the user when there are tasks running or queued → A dialog where the tasks running under its name are located. The sub-conversation sent by the front desk is counted under the name of the chat to which it belongs.
     * The subconversation itself does not appear in the sidebar and top prompts (see [ConversationStore.shownConversation]).
     */
    val runningByShown: StateFlow<Map<String, List<String>>> = activeConversations.map { active ->
        active.groupBy(store::shownConversation)
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The dialogue is being held outside the screen and is being run or queued (the top is "another n mission in progress"). */
    val otherRunning: StateFlow<List<String>> = combine(runningByShown, _ui.map { it.conversationId }.distinctUntilChanged()) { byShown, current ->
        byShown.keys.filter { it != current }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch { shownTask.collect { t -> if (t != null) live.onShown(t.first, t.second) } }
        // Line: Show only the items of the current conversation, clearly queued, which have not been removed by the service; fallback is indicated by the line SteerState.Next through the interpolation.
        // And the whole ChatUi combination (not just conversationId): The line is to be replaced when / is recreated, even if the number is the same.
        scope.launch {
            combine(followUps, _ui) { list, ui ->
                val id = ui.conversationId
                if (id == null) emptyList() else list.filter {
                    it.conversationId == id && !it.claimed && it.source == QueuedSource.Explicit
                }
            }.collect { queued -> _ui.update { if (it.queued == queued) it else it.copy(queued = queued) } }
        }
        // No matter who saves this dialogue on the screen (suspended capsule, timed task, here), fill in the saved copy.
        scope.launch {
            store.changes.collect { id ->
                if (id == _ui.value.conversationId) {
                    // This happens every time the task is running: the entire conversation JSON is read and parsed in the background, and returned to the main thread only for merging
                    val records = kotlinx.coroutines.withContext(io) { session.savedRecords(id) }
                    if (id == _ui.value.conversationId) {
                        live.syncSaved(id, session.saved(records))
                        refreshMainModel()
                    }
                }
                // There's another one in there: re-list
                if (id in _deleted.value && id !in deleting && store.turns(id).isNotEmpty()) _deleted.update { it - id }
            }
        }
        // In parallel, we'll only screen the progress of the mission of this dialogue
        scope.launch {
            takeoverStage.collect { s -> if (session.ownTask()) _ui.update { it.copy(takeoverStage = s) } }
        }
        // Only the criteria that are newly listed in the job: the old value at the time of subscription may be the previous task
        // Is there a screen as it is in each mission: in parallel, only the task of this dialogue is closed?
        scope.launch { screenOpen.collect { if (it && session.ownTask()) live.onScreenOpened() } }
        scope.launch { sandboxReady.collect { r -> _ui.update { it.copy(attachEnabled = r) } } }
        scope.launch { sharedFiles.collect { if (session.ownTask()) live.onSharedFiles(it) } }
        scope.launch { autoRead.collect { if (!it) autoReadKey = null } }
        scope.launch { generatedAudios.collect { if (session.ownTask()) live.onAudios(it) } }
        scope.launch { generatedPhotos.collect { if (session.ownTask()) live.onPhotos(it) } }
        scope.launch { generatedVideos.collect { if (session.ownTask()) live.onVideos(it) } }
        scope.launch { generatedMiniApps.collect { if (session.ownTask()) live.onMiniApps(it) } }
        scope.launch { runNotes.collect { notes -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withNotes(it, notes) }) } } }
        scope.launch { activities.collect { if (session.ownTask()) live.onActivities(it) } }
        scope.launch { steers.collect { if (session.ownTask()) live.onSteers(it) } }
        // The task is registered into the task list (the original words can be retrieved) may be later than its first state: the question and answer followed at that time will be supplemented with the original words.
        scope.launch { activeConversations.collect { live.fillGoal() } }
        scope.launch { summarizing.collect { set -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withSummarizing(it, set) }) } } }
        mainModels?.let { catalog -> scope.launch { catalog.changes.collect { refreshMainModel() } } }
        // The sharing of the annexes is privately owned and can be restored; only the one for the current dialogue is placed in the input box, while the rest is left in the respective drafts.
        sharedDrafts?.readAll()?.forEach { draft ->
            drafts.update { it + (draft.conversationId to ComposerDraft(input = draft.text,
                attachments = session.sharedAttachments(draft), sharedDraft = draft)) }
        }
        desking?.start()
        val current = store.currentChat() as? CurrentChat.Open
        val pending = sharedDrafts?.readPending()?.takeIf { current != null && it.conversationId == current.id }
        if (current != null && (current.id in drafts.value || pending != null)) {
            _ui.value = session.restoreDraft(_ui.value.rebuildForConversation(conversationId = current.id, exchanges = session.saved(current.id)))
                .copy(pendingSharedDraft = pending)
        }
        refreshMainModel()
    }

    val deleteBatch: StateFlow<DeleteBatch?> = _deleteBatch.asStateFlow()

    /** Operating App or website (most recently, object-related); topbar subtitle "working ... " . Used when not. */
    fun livePlace(ex: Exchange): String? =
        ex.activities.lastOrNull { !it.target.isNullOrBlank() }?.target?.let { where(it, appLabel) }

    /** The original words of the running task of the dialogue; the one in the sidebar "in progress" that has not been stored in the dialogue list is used as title. */
    fun runningGoal(conversationId: String): String? = runGoal(conversationId)

    // ChatSession
    fun busy() = session.busy()

    // ChatLiveFollow
    fun refresh() = live.refresh()

    // ChatConversationOps
    fun switchTo(conversationId: String) = chats.switchTo(conversationId)
    fun openConversationAt(id: String, target: ChatTarget) = chats.openConversationAt(id, target)

    /** The voice call record of this conversation (used to draw the start and end lines of the call on the chat page); if there is no conversation, it is empty. */
    fun calls(conversationId: String?): kotlinx.coroutines.flow.Flow<List<com.wangzan101.ultronpro.chat.ConversationCall>> =
        conversationId?.let(store::observeCalls) ?: kotlinx.coroutines.flow.flowOf(emptyList())
    /** The front desk has several things that are very well-titled ( "The Dialogue"); nothing is not well-behaved. */
    suspend fun deskTaskTitles(ids: List<String>): Map<String, String> =
        kotlinx.coroutines.withContext(io) { ids.mapNotNull { id -> store.title(id)?.let { id to it } }.toMap() }
    fun consumeJump(jump: ChatJump) = chats.consumeJump(jump)
    fun createProject(name: String): Result<Project>? = chats.createProject(name)
    fun renameProject(projectId: String, name: String): Result<Project>? = chats.renameProject(projectId, name)
    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = chats.projectDeleteImpact(projectId)
    fun deleteProject(projectId: String) = chats.deleteProject(projectId)
    fun openConversation(id: String) = chats.openConversation(id)
    fun newConversation(projectId: String? = null) = chats.newConversation(projectId)
    fun currentRunning(): Boolean = chats.currentRunning()
    fun deleteImpact(id: String): DeleteImpact = chats.deleteImpact(id)
    fun deleteConversation(id: String) = chats.deleteConversation(id)
    fun clearDeleteBatch() = chats.clearDeleteBatch()
    fun deleteConversations(ids: Collection<String>) = chats.deleteConversations(ids)
    fun renameConversation(id: String, title: String) = chats.renameConversation(id, title)
    fun setPinned(id: String, pinned: Boolean) = chats.setPinned(id, pinned)
    fun archiveConversation(id: String): Boolean = chats.archiveConversation(id)
    fun unarchiveConversation(id: String) = chats.unarchiveConversation(id)
    fun unarchiveConversations(ids: Collection<String>) = chats.unarchiveConversations(ids)
    fun archiveConversations(ids: Collection<String>): Int = chats.archiveConversations(ids)

    // ChatBranchOps
    fun branchTurn(key: String): Int? = branching.branchTurn(key)
    fun retryTurn(key: String): Int? = branching.retryTurn(key)
    fun clearBranchCopy() = branching.clearBranchCopy()
    suspend fun branchFrom(throughTurn: Int): String? = branching.branchFrom(throughTurn)
    suspend fun branchBefore(turn: Int): BranchRetry? = branching.branchBefore(turn)

    // ChatAttachmentOps
    fun attach(uris: List<String>, conversationId: String? = _ui.value.conversationId) = attaching.attach(uris, conversationId)
    internal fun importDeviceAttachments(conversationId: String, paths: List<String>, copy: suspend (String, String) -> com.wangzan101.ultronpro.core.workspace.DeviceFileImport) = attaching.importDeviceAttachments(conversationId, paths, copy)
    fun libraryTargetConversation(): String = attaching.libraryTargetConversation()

    /** The number of the current conversation; if it is still blank, it occupies the next line when creating a new conversation (the chat page stops at this line), which is used for calls to enter the current conversation. */
    fun claimConversation(): String = session.draftConversation()
    fun planLibraryAttachments(conversationId: String, sources: List<LibraryFileHandle>): LibraryAddPlan? = attaching.planLibraryAttachments(conversationId, sources)
    fun addLibraryAttachments(conversationId: String, items: List<LibraryStaged>, overLimit: Int = 0): LibraryMergeResult = attaching.addLibraryAttachments(conversationId, items, overLimit)
    fun addLibraryAttachment(conversationId: String, item: PendingAttachment, source: LibraryFileHandle? = null, release: () -> Unit = {}): LibraryAttachmentResult = attaching.addLibraryAttachment(conversationId, item, source, release)
    fun toggleAttachment(item: PendingAttachment): Boolean = attaching.toggleAttachment(item)
    fun removeAttachment(uri: String) = attaching.removeAttachment(uri)
    fun dismissRejected() = attaching.dismissRejected()

    // ChatDraftOps
    fun withDrafts(history: List<ConversationSummary>): List<ConversationSummary> = drafting.withDrafts(history)
    fun input(text: String) = drafting.input(text)
    internal fun saveDraftTexts(): List<String> = drafting.saveDraftTexts()
    internal fun restoreDraftTexts(saved: List<String>) = drafting.restoreDraftTexts(saved)
    fun openSharedDraft(
        prepared: SharedDraft,
        inCurrentConversation: Boolean = false,
        rejected: List<AttachmentFailure> = emptyList(),
        overLimit: Int = 0,
    ): Boolean = drafting.openSharedDraft(prepared, inCurrentConversation, rejected, overLimit)
    fun confirmPendingSharedDraft(): Boolean = drafting.confirmPendingSharedDraft()
    fun cancelPendingSharedDraft() = drafting.cancelPendingSharedDraft()

    // ChatSendOps
    fun quote(from: QuoteMessage.From, text: String) = sending.quote(from, text)
    fun addAnnotated(from: QuoteMessage.From, text: String, note: String = "") = sending.addAnnotated(from, text, note)
    fun removeQuote(index: Int) = sending.removeQuote(index)
    fun updateNote(index: Int, note: String) = sending.updateNote(index, note)
    fun clearQuote() = sending.clearQuote()
    fun send(text: String, check: Prerequisites.Check): Boolean = sending.send(text, check)
    fun startQueued() = sending.startQueued()
    fun cancelQueued(id: String): Boolean = sending.cancelQueued(id)
    fun editQueued(id: String): String? = sending.editQueued(id)
    fun withdrawSteer(messageId: String): Boolean = sending.withdrawSteer(messageId)
    fun editSteer(messageId: String): String? = sending.editSteer(messageId)
    fun editableTurn(key: String): Int? = sending.editableTurn(key)
    fun startEditMessage(turnIndex: Int): Boolean = sending.startEditMessage(turnIndex)
    fun cancelEditMessage() = sending.cancelEditMessage()
    fun hasPendingEditChanges(): Boolean = sending.hasPendingEditChanges()
    fun saveEditOnly(): Boolean = sending.saveEditOnly()
    fun saveEditAndResend(check: Prerequisites.Check): Boolean = sending.saveEditAndResend(check)
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean = sending.resendEditedTurn(turnIndex, check)
    fun dismissBlocked() = sending.dismissBlocked()
    fun cancel() = sending.cancel()
    fun resume() = sending.resume()
    fun takeOver() = sending.takeOver()
    fun handBack() = sending.handBack()
    fun finishedMyself() = sending.finishedMyself()
    fun skip() = sending.skip()
    fun answer(text: String) = sending.answer(text)
    fun approve(key: Int) = sending.approve(key)
    fun approveForTask(key: Int) = sending.approveForTask(key)
    fun decline(key: Int) = sending.decline(key)
    fun expandPip() = sending.expandPip()
    fun attendPip() = sending.attendPip()
    fun collapsePip() = sending.collapsePip()
    fun closePip() = sending.closePip()
    fun reopenPip() = sending.reopenPip()
    fun togglePipSound() = sending.togglePipSound()

    /** Let the service display the task [taskId] sent by the front desk (its dialogue number is the task number): the screen of the small window changes accordingly, and the dialogue on the screen remains unchanged. */
    fun showDeskScreen(taskId: String) = actions.show(taskId)

    /** The sound switch in the small window of the task sent by the front desk. */
    fun togglePipSoundIn(taskId: String) = actions.togglePipSoundIn(taskId)

    // ChatDesk
    /** Whether the chat page is on the screen or not: When the chat page is on the screen, the front desk will say a sentence on the page for the report in the background, and when it is not there, it will be handed over to Doudi (write back the conversation and send notifications). */
    fun pageShown(shown: Boolean) { desking?.pageShown(shown) }

    /** The person sent by the front desk is asking a question, and the user clicked [words] on the question card. */
    fun answerDeskTask(taskId: String, words: String) { desking?.answer(taskId, words) }

    /** The stop key of the input box: Stop everything you are doing in this session - tasks that are run directly, if the front desk has not finished replying, and everything sent by the front desk. */
    fun stopAll() {
        if (ui.value.composer == ComposerMode.Busy) cancel()
        desking?.stopAll()
    }

    /** Stop one piece dispatched by the front desk. */
    fun cancelDeskTask(taskId: String) { desking?.cancel(taskId) }

    /** When the thing you are doing ([taskId], that is, the conversation it is running in) requires you to take action, the button on the question card: only acts on this thing; the stop is still through ULTRON-PRO. */
    internal fun deskNeedOps(taskId: String) = NeedOps(
        cancel = { cancelDeskTask(taskId) }, resume = { actions.resumeIn(taskId) }, takeOver = { actions.takeOverIn(taskId) },
        handBack = { actions.handBackIn(taskId) }, finishedMyself = { actions.finishedMyselfIn(taskId) }, skip = { actions.skipIn(taskId) },
        approve = { actions.approveIn(taskId, it) }, decline = { actions.declineIn(taskId, it) },
        approveForTask = { actions.approveForTaskIn(taskId, it) },
    )

    // ChatNoteOps
    fun noteText(note: MemoryNote): String = noting.noteText(note)
    fun undoNote(runId: String, note: MemoryNote) = noting.undoNote(runId, note)
    fun usedMemoryTexts(ids: List<String>): List<String> = noting.usedMemoryTexts(ids)
    fun viewSkill(note: SkillNote) = noting.viewSkill(note)
    fun restoreSkill(runId: String, note: SkillNote) = noting.restoreSkill(runId, note)
    fun deleteSkill(runId: String, note: SkillNote) = noting.deleteSkill(runId, note)

    companion object {
        const val DONE_LINGER_MS = 3_000L

        internal fun reduce(ex: Exchange, s: TaskState, appLabel: (String) -> String = { it }, toolLabel: (String) -> String = { it }): Exchange =
            ChatReduce.reduce(ex, s, appLabel, toolLabel)

        internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String = ChatReduce.withAttachments(text, files)

        fun sizeLabel(bytes: Long): String = ChatReduce.sizeLabel(bytes)
    }
}
