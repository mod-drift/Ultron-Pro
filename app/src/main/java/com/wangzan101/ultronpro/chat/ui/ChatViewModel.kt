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
 * The status of the chat interface. The step list comes from the actual actions (activities) in the running event; If the progress line is the model step,
 * Only the status is displayed while waiting for the model. Messages sent in the input box are handed over to the front desk of the session (see [DeskChatOps]), and tasks sent by the front desk run within their respective subsessions.
 * The entire process uses only one instance; when the interface is closed and reopened, the steps of the task still remain.
 */
class ChatViewModel(
    internal val scope: CoroutineScope,
    taskState: StateFlow<TaskState>,
    internal val takeoverStage: StateFlow<Takeover.Stage>,
    internal val actions: TaskActions,
    internal val store: ConversationStore,
    /** Change the package name to the app's display name (for confirmation cards). */
    internal val appLabel: (String) -> String = { it },
    /**
     * Does the current task have a virtual screen? The screen only creates it the first time I open the app; tasks that haven't created a screen (pure dialogue, answerable without a phone) don't show picture-in-picture.
     * Q&A and confirmations are all available on chat cards.
     */
    internal val screenOpen: StateFlow<Boolean> = MutableStateFlow(false),
    /**
     * The operation record number of the recently completed task should be written down by the service before the report ends; When receiving the end status, it is attached to the Q&A section,
     * The card shows a "View Process." After that, it changed without altering the one that had already ended.
     */
    internal val endedRunId: StateFlow<String?> = MutableStateFlow(null),
    /**
     * The number of the running mission in the dialogue (it appears at the beginning of the task; Before the distribution is reached, it is null). Selected by dialogue, same as [endedRunIds].
     * Don't look at the service's external "displayed tasks": when in parallel, that might be another conversation. Attach it while running, and the "Run Process" can be activated immediately.
     */
    internal val liveRunId: (conversationId: String) -> String? = { null },
    /** The run record number of the most recently completed task for each conversation; If given, click the dialogue where the card is located; don't use the one above (it only follows the displayed tasks). */
    internal val endedRunIds: StateFlow<Map<String, String?>>? = null,
    /** Tasks in service display: (dialogue, status), written together; The interface recognizes the status of the dialogue it brings in; other dialogue states are not entered. */
    internal val shownTask: StateFlow<Pair<String, TaskState>?> = MutableStateFlow(null),
    /** The conversation where the task is running or queued. */
    internal val activeConversations: StateFlow<List<String>> = MutableStateFlow(emptyList()),
    /** The dialogue is the original words of the running task; Used when switching to display again. */
    internal val runGoal: (String) -> String? = { null },
    /** The conversation is about the current task and its own status (regardless of who the service is showing at this moment); After cutting, I used it to keep track of the Q&A steps. */
    internal val runState: (String) -> StateFlow<TaskState>? = { null },
    /** The dialogue is about the task taking over progress itself; The main chat question card is used to draw the takeover button for an ongoing task. */
    internal val runStage: (String) -> StateFlow<Takeover.Stage>? = { null },
    /** The initiator recorded in the runtime record (lowercase `RunOrigin`, null for initiation on mobile phones); Talk page Write the source above the bubble by clicking it. Read on the IO thread. */
    internal val runOrigin: suspend (runId: String) -> String? = { null },
    /** Memory and skill prompts added after completing the task, numbered according to the run. */
    internal val runNotes: StateFlow<Map<String, RunNotes>> = MutableStateFlow(emptyMap()),
    internal val learning: LearningActions? = null,
    /** Current memory entries (read from encrypted storage); The prompt text and the content of the "used" content are taken from here; the conversation file does not contain any content. */
    internal val memoryItems: StateFlow<List<MemoryItem>> = MutableStateFlow(emptyList()),
    /** Is the sandbox ready? */
    internal val sandboxReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** Files exported from the current task; Tasks are cleared by the service at the start. */
    internal val sharedFiles: StateFlow<List<SharedFile>> = MutableStateFlow(emptyList()),
    /** Audio generated by the current task and left in the workspace; Tasks are cleared by the service at the start. */
    internal val generatedAudios: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>> = MutableStateFlow(emptyList()),
    /** Graphs of the current task generated and left in the workspace; Tasks are cleared by the service at the start. */
    internal val generatedPhotos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>> = MutableStateFlow(emptyList()),
    /** Videos generated by the current task and left in the workspace; Tasks are cleared by the service at the start. */
    internal val generatedVideos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>> = MutableStateFlow(emptyList()),
    /** The small application stored in the current task, several batches written to the small application; Tasks are cleared by the service at the start. */
    internal val generatedMiniApps: StateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>> = MutableStateFlow(emptyList()),
    /** Copy the selected file (content URI string) into the inbox/ of the dialog workspace. */
    internal val importAttachments: suspend (conversationId: String, uris: List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
    /** Read the name, size, and whether the selected file (content URI string) is a photo; The disk read activity is placed by the caller to the background thread. */
    internal val describeAttachments: suspend (uris: List<String>) -> List<PendingAttachment> = { uris -> uris.map { PendingAttachment(it, it.substringAfterLast('/'), 0L) } },
    /** The description of the tool in the step line. */
    internal val toolLabels: ToolLabels = ToolLabels(),
    /** The tasks shown are actually done (activities in the running event). */
    internal val activities: StateFlow<List<RunEvent.Activity>> = MutableStateFlow(emptyList()),
    /** The interjections received and destinations of the displayed tasks. */
    internal val steers: StateFlow<List<SteerNote>> = MutableStateFlow(emptyList()),
    /** During the call, when waiting for the owner to reply, the next sentence sent in that conversation is passed on to the call (returns true, no task opening or interrupting); Returns false without waiting. */
    internal val ownerAnswer: (conversationId: String, text: String) -> Boolean = { _, _ -> false },
    /** Queue for the entire process; Here, only items in the current conversation that have not yet been taken by the service are taken. */
    private val followUps: StateFlow<List<QueuedFollowUp>> = MutableStateFlow(emptyList()),
    /** The runs (run numbers) that are currently being written after stopping; Under that round, it shows "Organizing what has been done...". */
    internal val summarizing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** Clock (milliseconds) for counting time. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** What happens if you delete a dialogue (see `ConversationDeleter.impact`). */
    internal val deletionImpact: (String) -> DeleteImpact = { DeleteImpact(runningTask = false, schedules = 0) },
    /** Delete a conversation and everything that belongs to it (see `ConversationDeleter.delete`). */
    internal val removeConversation: suspend (String) -> Unit = {},
    /** The page that remains running in the background after the task ends (up to one page globally); The conversation page displays a line below the round it came from, with the top bar stating "Backend maintains 1 webpage." */
    val keptPage: StateFlow<KeptPage?> = MutableStateFlow(null),
    /** Close the page you have left (the user clicks "Close" on that line). */
    private val closeKept: () -> Unit = {},
    /** Copy the source dialogue workspace's inbox/ (attachments) and generated audio, images, and videos (out/audio, out/images, out/video) when branching; If not injected, just copy the round. */
    internal val branchWorkspace: BranchWorkspace? = null,
    /** Branch title: Add a localized suffix after the source title or first sentence (truncate if too long); Default as is. */
    internal val branchTitle: (String) -> String = { it },
    /** Systematic sharing of draft persistence; The internal image file name becomes the content address of the app provider. */
    internal val sharedDrafts: SharedDraftStore? = null,
    internal val sharedDraftUri: (SharedDraftAttachment) -> String = { it.fileName },
    /** Where to read and write conversation records and copy branches. */
    internal val io: CoroutineContext = Dispatchers.IO,
    /** When learning from the user, do not start a new task, nor remember this sentence as having started. */
    internal val teaching: () -> Boolean = { false },
    internal val onTeachingBlocked: () -> Unit = {},
    /** Read a response; Do not perform if the sound model is not configured. */
    private val speakText: suspend (String) -> Unit = {},
    private val stopVoice: () -> Unit = {},
    private val voicePlayback: StateFlow<com.wangzan101.ultronpro.voice.VoicePlayback> =
        MutableStateFlow(com.wangzan101.ultronpro.voice.VoicePlayback.Idle),
    private val voiceReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** Automatically read aloud every completed answer; Default off. */
    internal val autoRead: StateFlow<Boolean> = MutableStateFlow(false),
    /** Play an audio segment in the workspace (dialogue number, path); By default, it is not done. */
    private val playAudio: suspend (String, String) -> Unit = { _, _ -> },
    /** Open a video in the workspace (dialogue number, path) with the system player; By default, it is not done. */
    private val playVideo: suspend (String, String) -> Unit = { _, _ -> },
    /** Take the first frame of a video in the workspace as the cover (dialogue number, path); Null when not retrieved. */
    private val videoPosterLoader: suspend (String, String) -> android.graphics.Bitmap? = { _, _ -> null },
    private val voiceFailed: (String) -> Unit = {},
    /** Project grouping list and deletion entry points; Display only as normal conversation when null. */
    internal val projectStore: ProjectStore? = null,
    internal val projectDeletionImpact: (String) -> ProjectDeleteImpact = { ProjectDeleteImpact(0, 0, 0) },
    internal val removeProject: suspend (String) -> Unit = {},
    internal val workspaceResolver: WorkspaceResolver? = null,
    /** Read-only directory of the main dialog; Model entry does not appear when not injected (old test/preview). */
    internal val mainModels: MainModelCatalog? = null,
    /** Chat at the front desk: type and hand over to the front desk of the conversation, and assign tasks as cards; If not given (only in testing), just start the quest as usual. */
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

    /** The front desk who takes over this conversation; If the conversation is not answered by the front desk or this is a subtask sent by the front desk, it is null (still speak directly to the task, see [ChatDesk.handles]). */
    internal fun deskFor(conversationId: String?): ChatDesk? = desking?.takeIf { it.handles(conversationId) }
    private var autoReadKey by session::autoReadKey
    private val _ui = session._ui
    private val _jump = session._jump
    private val drafts = session.drafts
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private val _branchCopy = session._branchCopy
    private val _deleteBatch = session._deleteBatch

    /** List of project groups; Do not display item groups when empty or not injected. */
    val projects: StateFlow<List<Project>> = projectStore?.projects ?: MutableStateFlow(emptyList())
    private val _collapsedProjects = MutableStateFlow<Set<String>>(emptySet())
    val collapsedProjects: StateFlow<Set<String>> = _collapsedProjects.asStateFlow()

    fun toggleProjectCollapsed(projectId: String) {
        _collapsedProjects.update { if (projectId in it) it - projectId else it + projectId }
    }

    /** The user closes the page left in the background on the conversation page. */
    fun closeKeptPage() = closeKept()

    /** Speaking state; Answer: Click the "Read Aloud/Stop" button below to display it. */
    val voice: StateFlow<com.wangzan101.ultronpro.voice.VoicePlayback> get() = voicePlayback

    /** Whether there are available sound models; Do not display the reading entry when not present. */
    val canSpeak: StateFlow<Boolean> get() = voiceReady

    /** True while read-aloud speech playback is loading or actively playing. */
    val reading: StateFlow<Boolean> = voicePlayback
        .map {
            it is com.wangzan101.ultronpro.voice.VoicePlayback.Loading ||
                it is com.wangzan101.ultronpro.voice.VoicePlayback.Playing
        }
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            voicePlayback.value is com.wangzan101.ultronpro.voice.VoicePlayback.Loading ||
                voicePlayback.value is com.wangzan101.ultronpro.voice.VoicePlayback.Playing,
        )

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

    /** Play the audio generated in this round; Read from the workspace of the task subsession [owner] during the frontend report. */
    fun playAudio(path: String, owner: String? = null) {
        val id = owner ?: _ui.value.conversationId ?: return
        launchPlayback { playAudio.invoke(id, path) }
    }

    /** Open a video generated from this round with the system player; The file is in the workspace of the [owner] conversation (a task subsession when reported by the front end), and null is the current conversation. */
    fun playVideo(path: String, owner: String? = null) {
        val id = owner ?: _ui.value.conversationId ?: return
        scope.launch { playVideo.invoke(id, path) }
    }

    /** The cover of the video card (first frame); Cannot retrieve null. */
    suspend fun loadVideoPoster(path: String, owner: String? = null): android.graphics.Bitmap? {
        val id = owner ?: _ui.value.conversationId ?: return null
        return videoPosterLoader(id, path)
    }

    val ui: StateFlow<ChatUi> = _ui.asStateFlow()
    val jump: StateFlow<ChatJump?> = _jump.asStateFlow()

    /** Selections for unmaterialized dialogues are saved by process-level [ConversationStore]; Only when the first sentence is accepted is it written into the adjacent file. */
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

    /** Choosing to affect only the next task; The task in progress continues to use the model snapshot frozen at startup. */
    fun chooseMainModel(choice: ModelChoice?) {
        val catalog = mainModels ?: return
        if (choice != null && catalog.usable(choice) == null) return
        val id = _ui.value.conversationId
        updateSettings { it.copy(main = choice) }
    }

    /** This dialogue is the main model's thinking level; null follows the global setting. Again, it only affects the next mission. */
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

    /** Reads the effective selection at this moment when constructing the front-end model; The first sentence selection for unplaced trades is also included. */
    internal fun effectiveMainModelChoice(id: String?): ModelChoice? =
        if (store.hasPendingMainChoice(id)) store.pendingMainChoice(id)
        else id?.let { runCatching { store.settings(it).main }.getOrNull() }

    /** Select binding when draft numbering is determined; After foreground rejection, move back to the null key. */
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

    /** Drafts that haven't been sent for the first sentence yet can also be retrieved from the sidebar; Conversations with existing history retain their original titles from the sidebar. */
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
     * Conversations with tasks running or queued for users → Conversations where tasks run under its name are located. Sub-chats sent out by the front desk count under the chat name they belong to,
     * Sub-dialogues themselves do not appear in the sidebar or top tips (see [ConversationStore.shownConversation]).
     */
    val runningByShown: StateFlow<Map<String, List<String>>> = activeConversations.map { active ->
        active.groupBy(store::shownConversation)
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Conversations on the screen with tasks running or queued besides this one (top "N other tasks in progress"). */
    val otherRunning: StateFlow<List<String>> = combine(runningByShown, _ui.map { it.conversationId }.distinctUntilChanged()) { byShown, current ->
        byShown.keys.filter { it != current }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch { shownTask.collect { t -> if (t != null) live.onShown(t.first, t.second) } }
        // Queue bar: only shows the current conversation, clearly queued, and items that have not yet been taken by the service; fallback is represented by the line SteerState.Next in the interspersed line.
        // Combined with the entire ChatUi (not just conversationId): When switching conversations or rebuilding ChatUis, even if the number does not change, the queue must be restored.
        scope.launch {
            combine(followUps, _ui) { list, ui ->
                val id = ui.conversationId
                if (id == null) emptyList() else list.filter {
                    it.conversationId == id && !it.claimed && it.source == QueuedSource.Explicit
                }
            }.collect { queued -> _ui.update { if (it.queued == queued) it else it.copy(queued = queued) } }
        }
        // No matter who saved this dialogue on the screen (Floating Capsule, Timed Quest, here), add the saved copy accordingly
        scope.launch {
            store.changes.collect { id ->
                if (id == _ui.value.conversationId) {
                    // When the task is running, it happens once every save cycle: the entire dialogue JSON is read and parsed in the background, and only merging is done back to the main thread
                    val records = kotlinx.coroutines.withContext(io) { session.savedRecords(id) }
                    if (id == _ui.value.conversationId) {
                        live.syncSaved(id, session.saved(records))
                        refreshMainModel()
                    }
                }
                // Deleted conversations are being saved again: relisted
                if (id in _deleted.value && id !in deleting && store.turns(id).isNotEmpty()) _deleted.update { it - id }
            }
        }
        // In parallel, only the progress of the task in this dialogue is shown on the screen
        scope.launch {
            takeoverStage.collect { s -> if (session.ownTask()) _ui.update { it.copy(takeoverStage = s) } }
        }
        // Only recognize new criteria listed during task in-progress: the old value at subscription may belong to the previous task
        // Whether the screen and state are the same as each task's own one: when running in parallel, only the task for the current dialogue on the screen is received.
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
        // Task registration to the task list (original words can be retrieved) may be later than its first status: the Q&A that followed at that time fills in the original text
        scope.launch { activeConversations.collect { live.fillGoal() } }
        scope.launch { summarizing.collect { set -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withSummarizing(it, set) }) } } }
        mainModels?.let { catalog -> scope.launch { catalog.changes.collect { refreshMainModel() } } }
        // Shared attachments have private copies that can be restored; Only put the current dialogue into the input box, leaving the rest in their respective drafts.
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

    /** Apps or websites currently in operation (recent events with objects); The top bar subtitle "In progress ..." is used. Null when not available. */
    fun livePlace(ex: Exchange): String? =
        ex.activities.lastOrNull { !it.target.isNullOrBlank() }?.target?.let { where(it, appLabel) }

    /** The dialogue is the original words of the running task; Use the 'In Progress' sidebar for the one not yet saved to the conversation list as the title. */
    fun runningGoal(conversationId: String): String? = runGoal(conversationId)

    // ChatSession
    fun busy() = session.busy()

    // ChatLiveFollow
    fun refresh() = live.refresh()

    // ChatConversationOps
    fun switchTo(conversationId: String) = chats.switchTo(conversationId)
    fun openConversationAt(id: String, target: ChatTarget) = chats.openConversationAt(id, target)

    /** The voice call record for this conversation (used to draw call start and end lines on the chat page); No dialogue is empty. */
    fun calls(conversationId: String?): kotlinx.coroutines.flow.Flow<List<com.wangzan101.ultronpro.chat.ConversationCall>> =
        conversationId?.let(store::observeCalls) ?: kotlinx.coroutines.flow.flowOf(emptyList())
    /** Several items assigned by the front desk are each given a pre-arranged title (used for "the matter in this conversation"); If it's not properly built, it's not inside. */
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

    /** The number of the current session; Or when a new conversation is blank, it occupies the next entry line (stop at this one on the chat page), used for calls and similar entries that need to be entered into the current conversation. */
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

    /** Let the service display the task sent by the front desk [taskId] (its dialogue number is the task number): the small window screen changes accordingly, but the dialogue on the screen remains unchanged. */
    fun showDeskScreen(taskId: String) = actions.show(taskId)

    /** The task sent by the front desk was the sound switch in the small window. */
    fun togglePipSoundIn(taskId: String) = actions.togglePipSoundIn(taskId)

    // ChatDesk
    /** Chat page on screen: When present, the front end will say a message on the page for backend reports; when absent, the backend will provide backups (write back to the conversation, send notifications). */
    fun pageShown(shown: Boolean) { desking?.pageShown(shown) }

    /** The front desk sent a question to ask a question, and the user clicked [words] on the question card. */
    fun answerDeskTask(taskId: String, words: String) { desking?.answer(taskId, words) }

    /** Stop button in the input box: Stop everything in this conversation—tasks that run directly, messages left unanswered by the front desk, and every task sent out by the front desk. */
    fun stopAll() {
        if (ui.value.composer == ComposerMode.Busy) cancel()
        desking?.stopAll()
    }

    /** Stopped the one sent by the front desk. */
    fun cancelDeskTask(taskId: String) { desking?.cancel(taskId) }

    /** When you need to do something ([taskId] that is, the dialogue it runs) to take action, the button on the question card is: only for this one; Stopping is still done via ULTRON-PRO. */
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
