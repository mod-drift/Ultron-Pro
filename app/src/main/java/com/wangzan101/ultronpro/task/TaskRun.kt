package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import android.graphics.Bitmap
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.browser.UserBrowser
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.cap.phone.display.PhoneViewport
import com.wangzan101.ultronpro.cap.phone.display.PipInput
import com.wangzan101.ultronpro.cap.phone.display.phoneViewport
import com.wangzan101.ultronpro.cap.sandbox.AndroidSandbox
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.JudgedOutcome
import com.wangzan101.ultronpro.core.agent.LearnGate
import com.wangzan101.ultronpro.core.agent.NoticeTurn
import com.wangzan101.ultronpro.core.agent.OutcomeJudge
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.StopSummary
import com.wangzan101.ultronpro.core.agent.TaskStages
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.run.ChildAgentRunner
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.ResourceScope
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.ManualControl
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.model.usage.PriceBook
import com.wangzan101.ultronpro.core.model.usage.RunUsageTally
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.record.RunHandle
import com.wangzan101.ultronpro.knowledge.FileRouteStore
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.imageModel
import com.wangzan101.ultronpro.settings.ttsModel
import com.wangzan101.ultronpro.settings.videoModel
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.voice.model.settingsProtocol
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The floating layer restores the routing of sound: only the takeover that actually hands the App to the user is processed; the takeover object always exists from the start of the task.
 * You cannot return early simply by being non-null. When waiting for takeover, webpage takeover or no takeover target, it will fall into the ordinary mobile phone audio path.
 */
internal fun restorePipSound(takeover: Takeover?, restorePhone: () -> Unit) {
    if (takeover?.unmute() != true) restorePhone()
}

/** The conditions for routing on the floating layer are the same as [restorePipSound]. */
internal fun mutePipSound(takeover: Takeover?, mutePhone: () -> Unit) {
    if (takeover?.muteBack() != true) mutePhone()
}

/** Resolve file-transcription exposure when phone tools are assembled; a stale voice selection only removes this tool. */
internal fun taskTranscribePort(
    run: com.wangzan101.ultronpro.core.run.RunProvenance,
    stt: com.wangzan101.ultronpro.voice.model.SttSelectionController,
    legacyPort: () -> com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort?,
    migratedPort: () -> com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort,
): com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort? {
    if (!OriginCapabilities.of(run).media) return null
    if (!stt.migrated) return legacyPort()
    return try {
        if (stt.batchModel() == null) null else migratedPort()
    } catch (_: com.wangzan101.ultronpro.voice.model.VoiceModelError) {
        null
    }
}

private val priceBook by lazy { PriceBook(ProviderStore.modelHttp) }

/**
 * All statuses of a task: virtual screen, loop, level, takeover, mute, monitoring. [TaskService] only cares about service lifecycle, intent distribution and notification.
 * This task's own stream is only synchronously written to the service's external stream when it is a "displaying" task ([service.taskState.shownRun]);
 * The writing of other tasks or old tasks replaced by new tasks only falls on one's own, and will not overwrite the one in the display.
 * [scope] is the scope of the service: the bypass coroutine is hung below it and is not canceled along with the task coroutine. It is canceled by [execute] at the end.
 * [slot] determines its notification number and button request code.
 */
class TaskRun(
    val conversationId: String,
    val goal: String,
    internal val service: TaskService,
    private val scope: CoroutineScope,
    val slot: Int = 0,
) : ScreenControl {
    override val manualControl = ManualControl { (pipInput.value as? PipInputImpl)?.cancelActiveTouch() }
    internal data class ManualTarget(val port: com.wangzan101.ultronpro.core.screen.uistate.ScreenPort, val identity: String, val width: Int, val height: Int, val inputWidth: Int, val inputHeight: Int)
    private var manualTarget: ManualTarget? = null
    internal var manualTargetNow: (suspend () -> ManualTarget?)? = null

    /** Only the currently running actual screen will be taken over. Input will not be enabled when there is already a main screen taken over or there is no screen. */
    override suspend fun beginScreenControl(): Boolean = beginScreenControl(ManualControl.Session())

    internal suspend fun beginScreenControl(session: ManualControl.Session): Boolean {
        if (stopPressed || job?.isActive != true || !manualControl.begin(session = session)) return false
        return try {
            val ready = manualControl.userInput(session) {
                val target = manualTargetNow?.invoke() ?: return@userInput false
                manualTarget = target
                true
            } == true
            if (ready) loop?.state?.value?.let(::publish) else endScreenControl(session)
            ready
        } catch (e: CancellationException) {
            withContext(NonCancellable) { endScreenControl(session) }
            throw e
        } catch (_: Exception) {
            endScreenControl(session)
            false
        }
    }

    private suspend fun endScreenControl(session: ManualControl.Session? = null): Boolean {
        var released = false
        manualControl.end(session) {
            manualTarget = null
            released = manualControl.state.value == ManualControl.State.Manual
            true
        }
        loop?.state?.value?.let(::publish)
        return released
    }

    override suspend fun continueAfterScreenControl() {
        val waitingTakeover = takeover?.stage?.value == Takeover.Stage.Waiting
        endScreenControl()
        if (waitingTakeover) takeover?.handBack()
    }

    /** After explicitly clicking "Continue", the task will be returned after completion, and closing the small window will not cancel it. */
    internal fun continueAfterPipControl(): Deferred<Unit> {
        val session = manualControl.currentSession
        val waiting = takeover?.takeIf { it.stage.value == Takeover.Stage.Waiting }
        val waitKey = waiting?.waitKey
        return scope.async {
            if (session != null && endScreenControl(session)) waiting?.handBack(waitKey)
        }
    }

    /** When the small window exits, it only returns the control it obtained, and the task can still wait for the user to confirm the takeover result. */
    internal fun releaseScreenControl(session: ManualControl.Session) {
        scope.launch { endScreenControl(session) }
    }

    internal suspend fun pipTargetReady(displayId: Int): Boolean {
        val target = manualTarget ?: return false
        val current = manualTargetNow?.invoke() ?: return false
        // The preview resolution can be changed, and the touch points are still mapped according to the logical size of the same screen.
        return current.identity == "phone:$displayId" && current.identity == target.identity &&
            current.inputWidth == target.inputWidth && current.inputHeight == target.inputHeight
    }

    private suspend fun manualInput(width: Int, height: Int, act: suspend (ManualTarget) -> com.wangzan101.ultronpro.core.screen.uistate.ActionResult): Boolean {
        val version = manualControl.version
        return manualControl.userInput {
            if (manualControl.version != version) return@userInput false
            val current = manualTargetNow?.invoke() ?: return@userInput false
            val target = manualTarget ?: return@userInput false
            if (target.identity != current.identity || width != current.width || height != current.height ||
                target.width != width || target.height != height || target.inputWidth != current.inputWidth || target.inputHeight != current.inputHeight) return@userInput false
            try { target.port.checkAppAccess(); act(target) is com.wangzan101.ultronpro.core.screen.uistate.ActionResult.Ok }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
        } ?: false
    }

    @Volatile internal var activePhoneDisplay: AgentDisplay? = null
    private var appliedViewport: Pair<Int, PhoneViewport>? = null

    override suspend fun resizeScreen(width: Int, height: Int): Boolean {
        if (width < 64 || height < 64 || job?.isActive != true) return false
        // The mobile/desktop viewport of the web page is managed by the browser itself; adjust the background mobile screen here.
        if (runState._webOpen.value) return false
        val display = activePhoneDisplay ?: return false
        val viewport = phoneViewport(width, height, service.resources.displayMetrics.densityDpi)
        if (appliedViewport == (display.displayId to viewport)) return true
        return manualControl.reconfigure {
            withContext(NonCancellable) {
                if (runState._webOpen.value || job?.isActive != true || activePhoneDisplay !== display || takeover?.handedOver == true) return@withContext false
                if (!display.resize(viewport.width, viewport.height, viewport.dpi)) return@withContext false
                appliedViewport = display.displayId to viewport
                manualTarget = manualTarget?.takeIf { it.identity == "phone:${display.displayId}" }?.copy(
                    width = display.previewWidth, height = display.previewHeight, inputWidth = display.width, inputHeight = display.height)
                // The new Surface does not accept input from the old screen until the first frame; the task is still on the same displayId.
                withTimeoutOrNull(2_000) { display.frames.filterNotNull().first() }
                true
            }
        }
    }

    override suspend fun touchScreen(width: Int, height: Int, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long, swipe: Boolean): Boolean {
        if (width <= 0 || height <= 0 || x1 !in 0 until width || x2 !in 0 until width || y1 !in 0 until height || y2 !in 0 until height) return false
        return manualInput(width, height) { target ->
            val start = controlPoint(x1, y1, width, height, target.inputWidth, target.inputHeight)
            val end = controlPoint(x2, y2, width, height, target.inputWidth, target.inputHeight)
            if (swipe) target.port.swipe(start.first, start.second, end.first, end.second, durationMs.coerceIn(50, 2_000))
            else target.port.tapXY(start.first, start.second)
        }
    }

    override suspend fun screenBack(width: Int, height: Int) = manualInput(width, height) { it.port.back() }
    override suspend fun screenText(width: Int, height: Int, text: String) = manualInput(width, height) { it.port.typeText(null, null, text) }
    internal val chipStages = TaskStages {
        try { service.refreshNotifications(this) } catch (e: RuntimeException) {
            // The action already ran. A notification failure must never turn it into a failed tool call.
            UltronProLog.w(TAG, "could not refresh stage notification", e)
        }
    }
    internal var provenance = RunProvenance()
    /**
     * The persistent generation of this conversation when it is created (enqueued) is the same as the one stored in the running ledger; write it back with it at the end,
     * If the dialogue is deleted before the end (the generation number has been increased by one), it cannot be written back in the round.
     */
    @Volatile internal var conversationEpoch: Long = 0L
    internal var triggerWindowKey: String? = null
    internal var triggerActionGoal: String? = null
    /** The text of the condition written by the user when the condition check is running; dialogs and notifications show it, not the generated check target [goal]. */
    internal var triggerCondition: String? = null
    internal var preauthorizedCallNumber: String? = null
    /** Run of the applet data source: only this applet can be written (see [com.wangzan101.ultronpro.core.run.RunSpec.miniappScope]); otherwise it is null. */
    internal var miniappScope: String? = null
    /** Which data source to run for (see [com.wangzan101.ultronpro.core.run.RunSpec.miniappFeed]); otherwise it is null. */
    internal var miniappFeed: String? = null
    /**
     * The Run sentence of the data source of the small application is shown to others (for the name of the data source, see [com.wangzan101.ultronpro.core.miniapp.Feeds.runTitle]);
     * [goal] is for unattended Run, with a fixed English ending and small application id. Others are null.
     */
    internal var feedTitle: String? = null
    /**
     * The user's sentence for people to see: the condition check displays the original text of the condition, the Run of the data source displays its name, and others display [goal] (the pair of invisible tags before and after the value filled in on the mini application page are removed, see [PageValues]).
     * This sentence is displayed in conversations, notifications, capsule cards, browser in-page cards, screen lists, and remote viewing, but [goal] is not displayed.
     */
    internal val shownGoal: String get() = triggerCondition ?: feedTitle ?: PageValues.plain(goal)
    internal var triggerThreadId: String? = null
    internal var mcpExternalId: String? = null
    /** Supplementary instructions attached when dispatching work at the front desk; when entering the task context, it is ULTRON-PRO's instructions, not the user's original words. None is null. */
    internal var brief: String? = null
    internal var channelPeer: ChannelPeer? = null
    /** The channel dialogue sent when this task asks questions to the owner (the channel task is its dialogue; the scheduled task is the private chat bound to the owner); when asked on the mobile phone, it is null. */
    @Volatile internal var askThread: String? = null
    /**
     * People in the group who are not the owner @ULTRON-PRO, and the owner does not allow others to use their mobile phones (see ChannelRuntime.allowsPhoneTasks): only chat.
     * Do not install mobile phone, browser, sandbox and other capabilities, do not provide tools to touch the host's data (RunSpec.guest), do not include the host's memory, data card, etc. in the prompt words.
     * Personal skills and knowledge notes, nor learning from this round, nor task summaries. Set it at the start of the race and keep it unchanged during the middle of the race.
     */
    @Volatile internal var guest = false
    internal var channelMessageId: String? = null
    /** The time when the main loop has given the ending; the time between the time when the result is actually sent out is used to locate the channel return delay. */
    @Volatile internal var resultReadyAtMs = 0L
        private set
    internal val conditionCheck get() = triggerActionGoal != null
    @Volatile internal var children: ChildAgentRunner? = null
    /** The external MCP server connected to this task; close the session when it ends. */
    @Volatile internal var mcpConnections: com.wangzan101.ultronpro.settings.McpConnections? = null

    /**
     * Of all the external MCP endpoints connected to this task, this is the only one handed over to toolDispatcher. If other sources (future extensions, etc.) also provide such endpoints, please enter them here.
     * No additional parameters are given to toolDispatcher; everything connected from each source belongs to the ResourceScope of the task, and is closed together at the end.
     */
    internal fun mcpEndpoints(): List<com.wangzan101.ultronpro.core.cap.mcp.McpConnection> = buildList {
        mcpConnections?.let { addAll(it.connections) }
    }
    /** The sandbox workspace used for this task (shares `p:<projectId>` with the project dialogue, and the rest follows the dialogue workspace). */
    internal val workspaceKey: WorkspaceKey by lazy { WorkspaceResolver.resolveFor(service, conversationId) }

    /** Your own copy; when it is displayed, it is written to the service's external copy simultaneously. [show] Copy the entire copy. */
    /** The app provides model sources, evaluation hooks, and screen screen switches. */
    internal val env = TaskEnvironment.of(service)
    /** The external conversation number of this dialogue: all the models built in this run (main, lightweight, picture viewing, and bypasses such as verification, intention judgment, stop explanation, etc.) use this. */
    internal val session = ModelSession.of(conversationId)
    /** execute is constructed once at the start; the main/light/visual, backup and failure prompts can only read this. */
    @Volatile internal var modelSnapshot: TaskModelSnapshot? = null
        private set
    /** The mobile phone services provided by the App (shared shell connection, "go to settings" prompt), memory, experience route, and recovery after abnormal exit. */
    internal val phoneServices = PhoneServices.of(service)
    internal val memoryRuntime = MemoryRuntime.of(service)
    internal val routeStore = FileRouteStore.shared(service)
    internal val recovery = TaskRecovery.of(service)

    /** The interface visible status of this task (14 Mirrored status streams + release lock + end flag). */
    internal val runState = TaskRunState(service, conversationId, env) { service.taskState.shownRun === this }

    /** Mute and other recovery records are separated according to it, and several tasks are recorded separately. */
    override val key: String = UUID.randomUUID().toString()
    internal val inbox = RunInbox()
    /** The sending and receiving, destination and withdrawal of interruptions. */
    private val steerCoordinator = SteerCoordinator(
        service, conversationId, runState, inbox,
        loop = { loop }, stopPressed = { stopPressed }, mcpExternalId = { mcpExternalId },
    )
    /** Life cycle control and user interaction (cancellation, takeover, question and answer, confirmation, closing). */
    private val runControl = TaskRunControl(
        service, conversationId, scope, runState, inbox,
        loop = { loop }, gate = { gate }, takeover = { takeover },
        children = { children }, job = { job },
        cancelRequested = { cancelRequested }, setCancelRequested = { cancelRequested = it },
        shownRef = { service.taskState.shownRun === this },
        publish = ::publish,
        key = key,
        setStopPressed = { stopPressed = it },
    )
    /** Post-closing explanation and learning. */
    private val runTeardown = RunTeardown(
        service, conversationId, goal, runState,
        kit = { kit }, env = env, memoryRuntime = memoryRuntime, snapshot = { modelSnapshot },
        routeStore = routeStore,
        noticeTainted = { noticeTainted }, provenance = { provenance },
    )
    /** When running on the mobile phone side (overlay sound, mute, target monitoring, browser page touch pause). */
    internal val phoneRuntime = PhoneRuntime(
        service, conversationId, scope, runState,
        publish = ::publish,
        phone = { phone }, takeover = { takeover }, gate = { gate },
        handoverRef = { handoverRef }, sideScope = { sideScope }, sandbox = { sandbox },
        setMuteFailedFor = { muteFailedFor = it },
        workspaceKey = { workspaceKey },
    )

    val state: StateFlow<TaskState> get() = runState.state
    val runId: StateFlow<String?> get() = runState.runId
    /** The file exported by this task; saved into the conversation with this round at the end. */
    val sharedFiles: StateFlow<List<SharedFile>> get() = runState.sharedFiles
    /** This task generates audio and leaves it in the workspace; when it ends, it saves the conversation with the round. */
    val audios: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>> get() = runState.audios
    /** A diagram is generated by this task and left in the workspace; it is saved into the conversation with this round at the end. */
    val photos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>> get() = runState.photos
    val videos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>> get() = runState.videos
    val miniapps: StateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>> get() = runState.miniapps
    val takeoverStage: StateFlow<Takeover.Stage> get() = runState.takeoverStage
    val frames: StateFlow<Bitmap?> get() = runState.frames
    /** The thumbnails of the personal assistant only include mobile phone images that are allowed to be displayed for this task. */
    val phoneFrames: StateFlow<Bitmap?> get() = runState.phoneFrames
    /** The activities from this task to this moment (actually done things); the cards of the suspended capsule are taken according to the task, not just the one on the display. */
    val activities: StateFlow<List<RunEvent.Activity>> get() = runState.activities
    /** The virtual screen number of this task; the screen is created when system commands, event tools, or the first time you open the app are used. It is -1 before and after it is released. */
    val displayId: StateFlow<Int> get() = runState.displayId
    /** The direct operation port of this task window; it is available only after the screen is created, and returns to null after it is released. */
    val pipInput: StateFlow<PipInput?> get() = runState.pipInput
    /** Whether the sound of the target of this task window has been restored by the user; the interface will display the button as "Restore Sound" or "Mute" accordingly. */
    val pipSoundOn: StateFlow<Boolean> get() = runState.pipSoundOn
    /** The built-in browser is being used at the moment (the interface of the tool is a web page); it is useless and will be false after the task is completed. */
    val webOpen: StateFlow<Boolean> get() = runState.webOpen
    /** The words inserted during this task and their whereabouts; the dialogue cards of the suspended capsule are obtained according to the task. */
    val steers: StateFlow<List<SteerNote>> get() = runState.steers

    /** Let the interface display this task: become the displayed task, and copy its own items to the external flow of the service. */
    fun show() = synchronized(service.taskState.shownLock) {
        service.taskState.shownRun = this
        runState.copyOut()
    }

    /** The coroutine running [execute] is filled in after the service is started. */
    @Volatile var job: Job? = null
        internal set(v) {
            field = v
            if (cancelRequested) v?.cancel()
        }
    @Volatile private var cancelRequested = false
    /** The user clicks stop: the interruptions that have not yet been handed over to the model are invalidated and will not be regarded as the next thing. */
    @Volatile internal var stopPressed = false
    @Volatile internal var loop: AgentLoop? = null
    val activeAsk: Delivery.Ask? get() = runControl.activeAsk
    @Volatile internal var gate: TaskGate? = null
    @Volatile var takeover: Takeover? = null
        internal set
    @Volatile var muteFailedFor: String? = null
        private set
    @Volatile private var awake: KeepAwake? = null
    /**
     * At the end of the service, there are still tasks lined up: first pick up a screen lock for the successor and then release your own. When the service ends, hand it to the one who released it, and it will run away, pick up its own share, and then release;
     * If there is no one to take over, or it ends before running, it will be released by the service. Otherwise, as soon as you release it, the screen will be turned off on the spot if the system's screen-off time has passed.
     * When taking over, the screen won't light up when I click on the lock. Once I start running, it stops waiting for it to be unlocked. Repeated releases will not overcount (see [SharedWakeLock]).
     */
    @Volatile internal var wakeHandoff: WakeLockPort? = null
    /** The shell process is gone, and the virtual screen and the App on it are gone together; the task cannot be continued. */
    @Volatile var shellDied = false
        internal set
    /** On the connected mobile phone side; the floating layer restores the sound and finds the current target App accordingly, and clears it at the end. */
    @Volatile internal var phone: PhoneSide? = null

    fun cancel() {
        runControl.cancel()
        if (manualControl.state.value != com.wangzan101.ultronpro.core.run.ManualControl.State.Automatic) {
            scope.launch { manualControl.close() }
        }
    }

    fun resume() {
        if (manualControl.state.value == com.wangzan101.ultronpro.core.run.ManualControl.State.Manual) {
            scope.launch { continueAfterScreenControl() }
            return
        }
        runControl.resume()
    }
    private fun takeoverAction(action: suspend (Takeover) -> Boolean) {
        val current = takeover ?: return
        scope.launch {
            manualControl.end {
                action(current).also { if (it) manualTarget = null }
            }
        }
    }

    fun takeOver(waitKey: Int?) = takeoverAction { it.handOver(waitKey) }
    fun handBack(waitKey: Int?) = takeoverAction { it.handBack(waitKey) }
    fun finishedMyself(waitKey: Int?) = takeoverAction { it.finishedMyself(waitKey) }
    fun skip(waitKey: Int?) = takeoverAction { it.skip(waitKey) }
    fun putAside(waitKey: Int?) = takeoverAction { it.putAside(waitKey) }

    /** Sound switch on the floating layer: If the sound has been restored, press it again to silence it; if it has not been restored, press it once to restore it (repeat the click to retry the actual action); it will not move when there is no mobile phone side or target App. */
    fun togglePipSound() = phoneRuntime.togglePipSound()

    /** Answer a question; when you are no longer waiting (answer after timeout or have already answered), call [tooLate] to tell the user that this answer is useless. */
    fun answer(text: String, tooLate: () -> Unit) = runControl.answer(text, tooLate)

    /** The channel has checked the question number; it is still answered by the same inbox to avoid bypassing the running life cycle. */
    suspend fun answerFromChannel(text: String, askId: String): Boolean = runControl.answerFromChannel(text, askId)
    suspend fun confirmFromChannel(choice: ConfirmChoice, askId: String): Boolean = runControl.confirmFromChannel(choice, askId)

    /** The new command replaces the unanswered general question; the old task is ended by canceling, and the queued new command is executed subsequently. */
    fun cancelAsk(askId: String): Boolean = runControl.cancelAsk(askId)

    /** New original words of the same conversation while the task is in progress will be handed over to the next model step; the preparation phase will also be queued in Inbox first. */
    fun steer(text: String, messageId: String = UUID.randomUUID().toString()) = steerCoordinator.steer(text, messageId)

    /** Remote append only belongs to the current task; it is mutually exclusive with status publishing, and the inbox is atomically checked to see whether it has ended/cancelled. */
    fun steerRemote(text: String): String? = steerCoordinator.steerRemote(text)

    /** Undo the sentence that was inserted on the mobile phone and the model has not been taken away; the sentence that has been taken away, ended or added by the computer (inbox rejection) returns false, and the destination remains unchanged. */
    fun withdrawSteer(messageId: String): Boolean = steerCoordinator.withdrawSteer(messageId)

    /** Chatting on the mobile phone can be transferred to the next task; remote chatting can only be used for the current task, and any unconsumed items will be invalidated, and the source and permissions will not be changed. */
    fun handoffUnconsumed(cancelled: Boolean = stopPressed) = steerCoordinator.handoffUnconsumed(cancelled)

    /** The ability groups (mobile phone, web page, sandbox) that were really used in this mission will be recorded in this round, and the next round will start in advance. */
    @Volatile var usedGroups: List<String> = emptyList()
        private set

    fun joinedSteers(): List<String> = steerCoordinator.joinedSteers()

    /** One-to-one correspondence with [joinedSteers]: the reply that is interrupted by each interruption is an empty string. */
    fun joinedInterrupted(): List<String> = steerCoordinator.joinedInterrupted()

    /** There is a one-to-one correspondence with [joinedSteers]: each interjection is given to the reply that has been finished before the model, and there is no empty string. */
    fun joinedFinished(): List<String> = steerCoordinator.joinedFinished()

    /** The interface in the running event should be the same: the actual thing done, and the intervention has been handed over to the model. */
    internal val liveEvents = object : RunSink {
        override fun event(e: RunEvent) {
            when {
                e is RunEvent.Activity -> synchronized(service.taskState.shownLock) {
                    val n = synchronized(runState.activityLog) { runState.activityLog += e; runState.activityLog.size }
                    runState._activities.value = runState.logView(n)
                }
                e is RunEvent.State && e.name == RunEvent.State.REPLY_INTERRUPTED -> steerCoordinator.onInterrupted(e.detail)
                e is RunEvent.State && e.name == RunEvent.State.REPLY_FINISHED_BEFORE_STEER -> steerCoordinator.onFinished(e.detail)
                e is RunEvent.State && e.name == RunEvent.State.STEER_RECEIVED -> steerCoordinator.onSteerReceived(e.detail)
            }
        }
    }

    /** The notification and card buttons all carry the declaration [key] to which they belong; clicking on old notifications and old cards that have been replaced does not count. */
    fun confirm(choice: ConfirmChoice, key: Int?) = runControl.confirm(choice, key)

    /**
     * The final state of the task: [execute] is written after the completion, without going through [publish]. Regardless of whether it is you or not, first record the running number of this time.
     * Under your own dialogue name ([TaskService.endedRunIds]), press the dialogue button when the interface receives the end status; also write [TaskService.endedRunId] when it is displayed.
     */
    fun end(end: TaskState) = runControl.end(end)

    /** Queuing when the parallel limit is exceeded; [dequeue] when released and started to run. */
    fun queue(position: Int) = runControl.queue(position)
    fun dequeue() = runControl.dequeue()

    /** The sandbox of this task: one copy per task (the export amount is calculated based on the task), and the workspace belongs to this conversation. */
    internal val sandbox by lazy { AndroidSandbox(service, SandboxState.get(service), onShared = ::addShared, keeper = { g, n -> com.wangzan101.ultronpro.chat.KeptFiles.keep(service, conversationId, g, n) }) }

    internal val audioSettings by lazy { com.wangzan101.ultronpro.settings.VoiceSettings.get(service) }

    /** Unmigrated tasks retain their original one-time port decisions; only migrated directory selections need to be dynamically refreshed. */
    private val legacyTranscribePort by lazy {
        val voiceModels = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(service)
        val choice = com.wangzan101.ultronpro.voice.SpeechSettings.get(service).choice.value as? com.wangzan101.ultronpro.voice.SpeechChoice.Provider
            ?: return@lazy null
        ProviderStore.get(service).provider(choice.providerId) ?: return@lazy null
        com.wangzan101.ultronpro.media.AndroidTranscribePort(service, conversationId, choice, voiceModels.stt) { workspaceKey }
    }

    /** Transcription port after migration: Directory and execution are determined by the current batch STT. Configuration failure will only make the transliteration tool unavailable. */
    internal val transcribePort: com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort?
        get() {
            if (!OriginCapabilities.of(provenance).media) return null
            val voiceModels = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(service)
            return taskTranscribePort(
                provenance,
                voiceModels.stt,
                legacyPort = { legacyTranscribePort },
                migratedPort = {
                    com.wangzan101.ultronpro.media.AndroidTranscribePort(service, conversationId, null, voiceModels.stt) { workspaceKey }
                },
            )
        }

    /**
     * Audio port for this task: It is created only when the user configures and opens the sound model and this is the owner's own task (mobile phone, private chat channel, timing).
     * Without it in group chat, computer, and subtasks, the audio tool will not be sent to the model.
     */
    internal val imageSettings by lazy { com.wangzan101.ultronpro.settings.ImageModelSettings.get(service) }

    /** The image port of this task: It is built only when the user selects the image service and model and this is the host's own task. */
    internal val imagePort by lazy {
        val state = imageSettings.state.value
        val choice = state.choice
        if (!state.active || choice == null || !OriginCapabilities.of(provenance).media) null
        else imageSettings.capabilities()?.let { caps ->
            com.wangzan101.ultronpro.settings.ProviderStore.get(service).imageModel(choice, caps, imageSettings)?.let { model ->
                com.wangzan101.ultronpro.media.AndroidImagePort(service, conversationId, model, caps, onGenerated = runState::addPhoto, onSaved = runState::addSaved)
            }
        }
    }

    /** Copy a picture in the workspace into a content URI readable by other apps (for sharing); it will be null if it is out of bounds, not a picture, or too large. */
    internal suspend fun shareWorkspaceImage(path: String): com.wangzan101.ultronpro.media.ShareableFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val trimmed = path.trim()
        val prefix = com.wangzan101.ultronpro.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!trimmed.startsWith(prefix)) return@withContext null
        val rel = trimmed.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
        val dirs = com.wangzan101.ultronpro.cap.sandbox.SandboxDirs(service)
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(com.wangzan101.ultronpro.chat.WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return@withContext null
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val mime = opts.outMimeType?.takeIf { it.startsWith("image/") } ?: return@withContext null
        com.wangzan101.ultronpro.media.ShareFileExporter(service).save(bytes, mime, trimmed.substringAfterLast('/'))
    }

    /**
     * Copy a video in the workspace into a content URI readable by other apps (for sharing), and use the same [com.wangzan101.ultronpro.media.ShareFileExporter] as the image;
     * Read and write at the same time, not reading the entire segment into the memory. It is null if it is out of bounds, not a video, or too large.
     */
    internal suspend fun shareWorkspaceVideo(path: String): com.wangzan101.ultronpro.media.ShareableFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val trimmed = path.trim()
        val prefix = com.wangzan101.ultronpro.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!trimmed.startsWith(prefix)) return@withContext null
        val rel = trimmed.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(trimmed.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("video/") } ?: return@withContext null
        val dirs = com.wangzan101.ultronpro.cap.sandbox.SandboxDirs(service)
        dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(com.wangzan101.ultronpro.chat.WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
                if (g.size > com.wangzan101.ultronpro.media.AndroidVideoPort.MAX_BYTES) null
                else com.wangzan101.ultronpro.media.ShareFileExporter(service).save(g.input(), mime, trimmed.substringAfterLast('/'))
            }
        }
    }

    /** The video port of this task: only given by the owner's own task. */
    internal val videoPort by lazy {
        if (!OriginCapabilities.of(provenance).media) null
        else com.wangzan101.ultronpro.media.AndroidVideoPort(service, conversationId)
    }

    internal val videoSettings by lazy { com.wangzan101.ultronpro.settings.VideoSettings.get(service) }

    /**
     * The video generation port for this task: The user has selected a video service and model, the selected service can still generate videos, and this is the owner's own task.
     * Which one and what protocol is determined by [com.wangzan101.ultronpro.settings.videoModel] according to the statement of the service provider; if the selection does not match, if it is not built, the tool will not appear.
     */
    internal val videoGenerationPort by lazy {
        val state = videoSettings.state.value
        if (!state.active || !OriginCapabilities.of(provenance).media) null
        else com.wangzan101.ultronpro.settings.ProviderStore.get(service).videoModel(state.choice, videoSettings)?.let { model ->
            com.wangzan101.ultronpro.media.AndroidVideoGenerationPort(
                service, conversationId, model,
                com.wangzan101.ultronpro.settings.ProviderStore.modelHttp,
                onProgress = { stage -> statusNote(tr(videoStageText(stage))) },
                onGenerated = ::addVideo,
            )
        }
    }

    internal val audioPort by lazy {
        val state = audioSettings.state.value
        if (!state.enabled || !OriginCapabilities.of(provenance).media) null
        else {
            val voiceModels = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(service)
            if (voiceModels.tts.migrated) migratedAudioPort(voiceModels, state) else legacyAudioPort(state)
        }
    }

    private fun legacyAudioPort(state: com.wangzan101.ultronpro.settings.VoiceSettingsState): com.wangzan101.ultronpro.media.AndroidAudioPort? {
        val choice = state.choice ?: return null
        return audioSettings.capabilities()?.let { caps ->
            com.wangzan101.ultronpro.settings.ProviderStore.get(service).ttsModel(choice, caps)?.let { model ->
                buildAudioPort(model, caps, choice.voice, choice.speed)
            }
        }
    }

    private fun migratedAudioPort(
        voiceModels: com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment,
        state: com.wangzan101.ultronpro.settings.VoiceSettingsState,
    ): com.wangzan101.ultronpro.media.AndroidAudioPort? {
        val ref = voiceModels.tts.current() ?: return null
        return try {
            val protocol = voiceModels.tts.requireModel(ref).model.tts?.protocol
                ?.let { it.settingsProtocol() } ?: return null
            val caps = audioSettings.capabilities(protocol)
            val model = voiceModels.tts.createSpeaker(service, ref, caps)
            buildAudioPort(model, caps, state.voice, state.speed)
        } catch (_: com.wangzan101.ultronpro.voice.model.VoiceModelError) {
            null
        }
    }

    private fun buildAudioPort(
        model: com.wangzan101.ultronpro.core.model.TtsModel,
        caps: com.wangzan101.ultronpro.core.model.TtsCapabilities,
        defaultVoice: String,
        defaultSpeed: Float,
    ): com.wangzan101.ultronpro.media.AndroidAudioPort =
        com.wangzan101.ultronpro.media.AndroidAudioPort(
            service, conversationId, model, caps, onSaved = ::addSavedAudio,
            onGenerated = ::addAudio, defaultVoice = defaultVoice.ifBlank { null }, defaultSpeed = defaultSpeed,
            onSpeak = { response -> (service.application as com.wangzan101.ultronpro.UltronProApp).voicePlayer.play(response.bytes, response.mime) },
            resolveWorkspace = { workspaceKey },
        )

    /** The sandbox exported a file (share_file or `ultronpro share`). */
    fun addShared(f: SharedFile) = runState.addShared(f)

    /** The audio capability generates a piece of audio (called back by the port when written to the workspace). */
    fun addAudio(a: com.wangzan101.ultronpro.core.agent.GeneratedAudio) = runState.addAudio(a)

    /** The audio capability saves a piece of audio into the music library: as a file exported in this round, a card appears in the chat. */
    fun addSavedAudio(s: com.wangzan101.ultronpro.core.model.SavedAudio) = runState.addSavedAudio(s)

    fun addVideo(v: com.wangzan101.ultronpro.core.agent.GeneratedVideo) = runState.addVideo(v)
    fun addMiniApp(m: com.wangzan101.ultronpro.core.miniapp.MiniAppMark) = runState.addMiniApp(m)

    fun addSaved(s: com.wangzan101.ultronpro.core.cap.image.SavedImage) = runState.addSaved(s)

    fun clearTakeoverStage() = runState.clearTakeoverStage()

    /** The status to be displayed at this moment; it is empty when it has ended, and the notification will not be redrawn. */
    fun shownState(): TaskState? = runState.shownState()

    /** Because the model fails and the main model has not passed the test at that company, you are prompted to go to that company to "retest" (see [RetestHint]). When testing the main model, the configuration in the settings is not checked. */
    private fun withRetestHint(end: TaskState): TaskState {
        if (end !is TaskState.Failed || env.modelFactory !== TaskEnvironment.defaultModelFactory) return end
        return RetestHint.apply(end, modelSnapshot?.retestProvider) { tr(R.string.fail_model_untested, it) }
    }

    /** Execute ends; split into independent functions to reduce the suspend state machine of execute (oversized suspend functions will be rejected by the ART validator). */
    private suspend fun cleanup(c: RunAssembly) {
        withContext(NonCancellable) { manualControl.close() }
        manualTarget = null
        manualTargetNow = null
        activePhoneDisplay = null
        if (resultReadyAtMs == 0L) resultReadyAtMs = SystemClock.elapsedRealtime()
        handoffUnconsumed()
        c.side.cancel()
        c.approval?.let { (service.application as UltronProApp).approvalControl.end(it) }
        runState._frames.value = null
        runState._phoneFrames.value = null
        runState._webOpen.value = false
        synchronized(runState.publishLock) { runState.ended = true }
        if (awake != null && service.hasQueuedRuns()) wakeHandoff = service.wakeLock.lease().also { it.acquire() }
        awake?.close()
        awake = null
        c.shellDeath?.let { d -> runCatching { c.shellBinder?.unlinkToDeath(d, 0) } }
        loop = null
        children = null
        // Close it early: you have to wait for the screen and web page to finish later; when resources are closed, they will be closed again (only once, not repeated)
        mcpConnections?.close()
        mcpConnections = null
        c.mcpEvents?.close()
        c.liveFeed?.close()
        gate = null
        takeover = null
        handoverRef = null
        sideScope = null
        // Return the borrowed page to the browser page (before closing the web page)
        withContext(Dispatchers.Main + NonCancellable) { runCatching { UserBrowser.existing()?.loans?.end(key) } }
        withContext(Dispatchers.IO + NonCancellable) {
            // If there is an error in the previous step, the screen and web page display will also be displayed (in the reverse order of creation)
            try {
                // First decide where to keep the apps on the ULTRON-PRO screen (move the remaining apps to the back of the home screen and turn off the ones that are making sounds), release the screen, and then restore to mute: the remaining ones will not suddenly make sounds.
                val apps = phone?.takeIf { !shellDied }?.let { p ->
                    p.display.current?.let { d -> AppsAfterTaskEnd.finish(p.shell, d.displayId, c.afterTask) }
                }
                c.record?.let { r ->
                    apps?.let { r.event(RunEvent.State(System.currentTimeMillis(), "apps_after_task", it.detail)) }
                    val cost = c.tally.cost?.let { usage ->
                        val tables = usage.tariffsWithUsage().associateWith { id ->
                            withTimeoutOrNull(2_000L) { priceBook.table(id) }.also {
                                if (it == null && BuildConfig.DEBUG) Log.d(TAG, "$id Price list is currently unavailable")
                            }
                        }
                        usage.estimate(tables)
                    }
                    r.event(c.tally.event(System.currentTimeMillis(), cost))
                    r.close()
                    if (BuildConfig.DEBUG) c.runRecords?.mirrorToExternal(r.runId)
                }
                // When recovering an error, you must also remove the "running" registration, otherwise this record will never be restored.
                try { c.mute?.restoreAll() } finally { recovery.endRun(key) }
                // Restore the system animation when there are no other tasks running (this process can be written directly, and it can be restored even if the assistant is interrupted)
                if (c.connection != null) runCatching { recovery.releaseAnimations(phone?.shell?.takeIf { !shellDied }) }
                c.watcher?.close()
            } finally {
                c.resources.close()
            }
        }
        phone = null
        // Clear the screen after it is released and before the end of the external report: the interface sees that there is no screen when the task ends.
        runState._displayId.value = -1
        // Put the screen together with the seat (it will be placed again in onEnded, there is no harm in repeating it): otherwise the two tasks using the mobile phone will end at the same time.
        // When each locked the phone, he saw that the other one was still occupying the seat and both were waiting. The phone never locked.
        service.center.seats.release(key)
        runState._pipInput.value = null
        runState._pipSoundOn.value = false
        runState._appShown.value = false
        if (c.connection != null) phoneServices.sharedShell.release()
        // This time, the phone has been unlocked before the lockback task is hung; there are other tasks running and waiting, and they are all completed and locked back here (return immediately when there is no task)
        withContext(Dispatchers.Main + NonCancellable) { service.finishTaskRelock(this@TaskRun) }
    }

    suspend fun execute(priorTurns: List<Turn>): TaskState {
        noticeTainted = NoticeTurn.tainted(priorTurns)
        guest = channelPeer?.let { peer ->
            peer.group != null && (service.application as UltronProApp).channels.runtimeFor(peer.channelId)?.allowsPhoneTasks(peer) != true
        } ?: false
        phone = null
        val a = RunAssembly(
            traces = (service.application as UltronProApp).detailedTraces,
            // Bypass coroutine during the task (assistant connection status, mute and removal monitoring, status release), canceled when the task ends
            side = CoroutineScope(
                scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
                    CoroutineExceptionHandler { _, e -> UltronProLog.w(TAG, "task side job failed", e) },
            ),
        )
        sideScope = a.side
        try {
            // When you start running, take the wake lock according to the current state (preparing), and it is the first thing to execute:
            // The screen does not turn off during preparation and reasoning before the first steps of reading dialogue settings, opening models, reading knowledge, choosing routes, and judging intentions.
            // All preparations should be done after this. Don't move in front of the lock again.
            awake = KeepAwake(service.wakeLock.lease(), a.side).also { it.onState(runState._state.value) }
            // The share that was held for this person in the previous mission, take your own and let it go.
            wakeHandoff?.release()
            wakeHandoff = null
            // Each time it is started (the UI, timing, and channels are the same), the corresponding conversation is reread (the sub-conversation sent by the front desk follows the front desk conversation); after that, only this immutable route is used for the entire run.
            val (choice, effort) = withContext(Dispatchers.IO) {
                runCatching {
                    val conversations = ConversationStore.shared(service)
                    conversations.runMainChoice(conversationId) to conversations.runReasoningEffort(conversationId)
                }.getOrDefault(null to null)
            }
            val snapshot = env.modelSnapshot(service, session, choice, effort).also { modelSnapshot = it }
            val m = assembleModels(snapshot) ?: return TaskState.Failed(tr(R.string.fail_no_main_model), FailKind.Environment)
            val ph = assemblePhone(a)
            val taskGate = assembleGate(ph)
            val rec = assembleRecord(a)
            val mem = assembleMemory(m, ph)
            // There is no web tool when there is no WebView in the system
            val web = assembleWeb(a, ph)
            if (conditionCheck && web == null) return TaskState.Failed(tr(R.string.fail_no_web), FailKind.Environment)
            lendPage(a, m, ph, web)
            val pr = assemblePrompt(a, priorTurns)
            val t = assembleTools(a, m, ph, mem, rec, pr, web)
            val agent = assembleAgent(a, m, ph, taskGate, mem, rec, pr, web, t, priorTurns)
            assembleTakeover(a, agent, ph, t)
            val end = withContext(a.tally) { agent.run(pr.runSpec, inbox) }
            resultReadyAtMs = SystemClock.elapsedRealtime()
            return end.also { manualControl.awaitAutomatic(); usedGroups = agent.usedGroups.toList() }.let(::localizeTaskFailure).let(::withRetestHint)
        } finally {
            cleanup(a)
        }
    }

    @Volatile internal var handoverRef: Takeover? = null
    @Volatile private var sideScope: CoroutineScope? = null

    /** After the task is completed, you will determine the outcome and learn things you need to use; fill in [execute]. */
    @Volatile internal var kit: LearnKit? = null

    /** The text that was being written when stopped (the visible text that the model requested has flowed out); it is taken before the end, and the state is changed to the final state after the end. */
    fun draftText(): String? = runState.draftText()

    /** Is there anything to explain after stopping: I have done at least one thing, or I have already written something when I stopped. */
    fun hasStopMaterial(draft: String?): Boolean = runState.hasStopMaterial(draft)

    /** Breakpoint explanation after real failure: Just press the record to fight, no longer ask the model, and do not change the short failure reason into success. */
    suspend fun checkpointSummary(): String? = runTeardown.checkpointSummary()

    /**
     * After the user stops: Write a few lines to explain what has been done this time (see [StopSummary]), only read the running record, and no longer operate anything.
     * The lightweight model is given priority, and the main model is not used. If there is no model, error, or timeout, just press the record to fight directly. null if there is nothing to explain.
     */
    suspend fun stopSummary(draft: String?): String? = runTeardown.stopSummary(draft)

    /**
     * Called after the result is handed over to the user (without delaying or changing the handed-over answer): the answer is determined according to the user's requirements ([OutcomeJudge], lightweight models are given priority),
     * Record the running record and this round of dialogue; only the route that is completed ([LearnGate]) will be recorded, and the replayed route will be recorded as successful.
     * If there is no decision to give up, fail, or cancel (the outcome is already clear), null will be returned; if the decision is not successful, [RunOutcome.Unknown] will be returned.
     */
    suspend fun settleOutcome(end: TaskState, conversations: ConversationStore): JudgedOutcome? = runTeardown.settleOutcome(end, conversations)

    /**
     * Called after the result notification is sent: write down the results of the personal skills used, retrieve memories, draft skills, and the prompts are hung on the result card of this round and saved in the dialogue.
     * It runs in the process-level scope and will not be interrupted when the service exits.
     */
    /** Is there any notification reminder in this conversation when starting work (see [NoticeTurn]); [execute] Initially, it is determined by all the rounds saved. */
    @Volatile internal var noticeTainted = false

    suspend fun learnAfter(end: TaskState, outcome: RunOutcome?, conversations: ConversationStore) = runTeardown.learnAfter(end, outcome, conversations)

    private fun videoStageText(stage: com.wangzan101.ultronpro.core.model.VideoJobStage): Int = when (stage) {
        com.wangzan101.ultronpro.core.model.VideoJobStage.Submitted -> R.string.task_video_submitted
        com.wangzan101.ultronpro.core.model.VideoJobStage.Queued -> R.string.task_video_queued
        com.wangzan101.ultronpro.core.model.VideoJobStage.Running -> R.string.task_video_running
    }

    /** The description of the background step is written on the task card (the note of the current step); it does not move when it is not working (paused/ended). */
    private fun statusNote(text: String) {
        val s = state.value as? TaskState.Running ?: return
        publish(s.copy(note = text))
    }

    internal fun publish(state: TaskState) {
        // After being moved and before being blocked by the gate, the loop may still be reasoning: first display the pause to the outside world.
        // The final state reported by the loop itself is not sent out: the final state is only written by [end] after remembering the running number, otherwise the interface receives the end first and cannot get the number.
        if (!TaskService.loopMayPublish(state)) return
        val shown = when {
            state is TaskState.Running && manualControl.state.value in setOf(com.wangzan101.ultronpro.core.run.ManualControl.State.Requesting, com.wangzan101.ultronpro.core.run.ManualControl.State.Manual) ->
                TaskState.Held(TaskGate.paused(tr(R.string.gate_user_on_page)))
            state is TaskState.Running && gate?.movedAwayPending == true -> TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY))
            // The user operates on the borrowed page: pause is also displayed before reaching the level.
            state is TaskState.Running && gate?.userOnPagePending == true -> TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE))
            else -> state
        }
        synchronized(runState.publishLock) {
            if (runState.ended) return
            runState.setState(shown)
            awake?.onState(state)
        }
        service.refreshNotifications(this)
    }

    /** Instructions at the top of the web page takeover interface: If there is a reason for the takeover, please bring the product, amount, and address when making payment. */
    internal fun takeoverMessage(state: TaskState): String? = runControl.takeoverMessage(state)

    internal companion object {
        /** The interval between picture-in-picture images in the web interface. */
        const val WEB_FRAME_MS = 500L
        const val SHELL_WAIT_MS = 15_000L
        const val DISPLAY_RETRY_MS = 1_000L
        val WAITING_DISPLAY: String get() = tr(R.string.task_waiting_display)
        const val A11Y_WAIT_MS = 5_000L
        val NO_PHONE_HELPER: String get() = tr(R.string.task_no_phone_helper)
        val NO_PHONE_HELPER_USB: String get() = tr(R.string.task_no_phone_helper_usb)
        val NO_PHONE_HELPER_SHIZUKU: String get() = tr(R.string.task_no_phone_helper_shizuku)
        const val TAG = "UltronProTask"
    }
}
