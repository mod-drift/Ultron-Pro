package com.wangzan101.ultronpro.voicecall.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.ultronpro.ui.components.appDetailsIntent
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.CallVoiceProfile
import com.wangzan101.ultronpro.calls.CallVoiceProtocol
import com.wangzan101.ultronpro.calls.VolcRealtimeClient
import com.wangzan101.ultronpro.calls.VolcRealtimeConfig
import com.wangzan101.ultronpro.calls.VolcRealtimeCredentials
import com.wangzan101.ultronpro.calls.VolcRealtimeException
import com.wangzan101.ultronpro.core.agent.Turn as ChatTurn
import com.wangzan101.ultronpro.core.assembly.DeskToolIndex
import com.wangzan101.ultronpro.core.frontdesk.DeskPersona
import com.wangzan101.ultronpro.core.frontdesk.DeskPrompt
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.frontdesk.opening
import com.wangzan101.ultronpro.frontdesk.DeskRegistry
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.voice.cascade.CallUse
import com.wangzan101.ultronpro.voice.cascade.CascadeEngine
import com.wangzan101.ultronpro.voice.model.CallEngine
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.ui.MicDenial
import com.wangzan101.ultronpro.voicecall.AndroidVoiceCallAudio
import com.wangzan101.ultronpro.voicecall.EndReason
import com.wangzan101.ultronpro.voicecall.VoiceCallAudioRoute
import com.wangzan101.ultronpro.voicecall.VoiceCallFeed
import com.wangzan101.ultronpro.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.wangzan101.ultronpro.voicecall.RingBuffer
import com.wangzan101.ultronpro.voicecall.VoiceCallRequest
import com.wangzan101.ultronpro.voicecall.VoiceCallSession
import com.wangzan101.ultronpro.voicecall.VOICECALL_IDLE_CUE
import com.wangzan101.ultronpro.voicecall.VoiceCallState
import com.wangzan101.ultronpro.voicecall.VoiceCallTranscript
import com.wangzan101.ultronpro.voicecall.VoiceDeskBridge
import com.wangzan101.ultronpro.voicecall.deskReportSpeech
import com.wangzan101.ultronpro.voicecall.typedDeskResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import android.graphics.Bitmap
import com.wangzan101.ultronpro.voicecall.VoiceCallTaskLink
import com.wangzan101.ultronpro.voicecall.VoiceCallConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/**
 * The things held on the page side of a call: conversation, whether there are tasks being done at the front desk ([busy]), hands-free, transcription, the conversation flow on the screen, and whether the page is displayed at the moment;
 * [screens] is a task session with a virtual screen (or a web page) at this time, where "see the picture" is displayed on the taskcard; [frames] gives a real-time picture of the screen by the task.
 */
@Stable
class VoiceCallHolder(
    val session: VoiceCallSession,
    val busy: StateFlow<Boolean>,
    val audioRoute: VoiceCallAudioRoute,
    val transcript: VoiceCallTranscript,
    val feed: VoiceCallFeed,
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** Click this for subsequent conversations: call recording and jumping back to chat. */
    val conversationId: String = "",
) {
    /** The number of this call (the one in the call record). */
    val callId: String get() = transcript.callId

    /** The screen of which task is being viewed on the call page (task session number); hide it and then bring it back to continue viewing. */
    var watching by mutableStateOf<String?>(null)
}

/** Which stage the call page is at at the moment: access control (no call yet) or in call. */
sealed interface VoiceCallStage {
    data class Gate(val stage: VoiceCallGateStage) : VoiceCallStage
    data class InCall(val call: VoiceCallHolder) : VoiceCallStage
}

/**
 * Assembly and status control of call page. All production dependencies are injected ([deps]); a call starts from [start]:
 * Lack of credentials/lack of permissions for advanced access control, the session will be created only after all the credentials are provided. The call follows the foreground of this conversation: the front-end tool for model adjustment is executed by [VoiceDeskBridge],
 * Always launch in the call coroutine domain, not in the session event loop, etc.; the report of the background task is handed back to the call by the front desk.
 */
@Stable
class VoiceCallController(
    internal val deps: VoiceCallDeps,
    private val micGranted: () -> Boolean,
    private val micPermanentlyDenied: () -> Boolean,
    private val markMicDenied: () -> Unit,
) {
    var stage by mutableStateOf<VoiceCallStage?>(null)
        private set

    /** Put the call page to the top (return to it if it is in the page stack, push it in if it is not there); the host takes the navigation. */
    var showPage: () -> Unit = {}
    /** The call page leaves the page stack (it returns one page when it is at the top); the host picks up the navigation. */
    var hidePage: () -> Unit = {}

    /** There is an uncompleted call (calculated in connection with the pass, the in-line, the error, etc.): other pages top this way show "Calling back." */
    val live: VoiceCallHolder?
        get() = (stage as? VoiceCallStage.InCall)?.call?.takeIf { it.session.state.value !is VoiceCallState.Ended }

    @Volatile private var currentRealtime: CallRealtimeSession? = null
    private var callScope: CoroutineScope? = null

    /** After migration both entry points resolve the active model through this one controller. */
    private val realtime = VoiceModelEnvironment.get(deps.context).realtime
    private val cascade = CascadeEngine(deps.context)

    /** Standard calls (listen → think → speak) need no realtime model; their gate is the cascade's readiness. */
    private fun standard(): Boolean = realtime.migrated && cascade.engine(CallUse.InApp) == CallEngine.Standard

    /** The active realtime profile; legacy reads the profile store, migrated reads the catalog. */
    private fun activeProfile(): CallVoiceProfile? {
        if (!realtime.migrated) return deps.profile()
        val ref = realtime.current() ?: return null
        return runCatching { realtime.profile(ref) }.getOrNull()
    }

    private fun activeCredentials(profile: CallVoiceProfile): VolcRealtimeCredentials? =
        if (realtime.migrated) runCatching { realtime.credentials() }.getOrNull()
        else deps.credentials(profile.id)

    /** Remove the coroutine domain of the current call (change to a new one, put away the final call, when the host leaves); the session itself is already in the final state or the callee will end in the final state first. */
    private fun cancelCallScope() {
        callScope?.cancel()
        callScope = null
        currentRealtime = null
    }

    /** Entrance (handset button/capsule menu/direct extra): active calls are only re-displayed, and final calls are replaced with a new one. */
    fun start() {
        val current = stage
        if (current is VoiceCallStage.InCall) {
            if (current.call.session.state.value !is VoiceCallState.Ended) {
                showPage()
                return
            }
            // The final call is about to be replaced by a new pass or a door ban: the lead is releasing its audio route
            runCatching { current.call.audioRoute.end() }
        }
        if (standard()) {
            if (cascade.blocker(CallUse.InApp) != null) {
                stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedListenSpeak)
                return
            }
            when {
                micGranted() -> openCall()
                micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
                else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
            }
            return
        }
        val profile = activeProfile()
        if (profile == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        // The protocol does not support silent calls in application, door-bar pages are indicated and attracted to configuration
        if (!profile.protocol.supportsInAppCall) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        if (!profile.credentialsConfigured || activeCredentials(profile) == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        when {
            micGranted() -> openCall()
            micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
            else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
        }
    }

    /** The result of the system permission box: it was provided directly; it was not given and no longer asked, and changed to " go settings". */
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            openCall()
        } else {
            markMicDenied()
            stage = VoiceCallStage.Gate(
                if (micPermanentlyDenied()) VoiceCallGateStage.PermissionDenied else VoiceCallGateStage.NeedPermission,
            )
        }
    }

    /** Check again when returning to the front desk: open the permission directly in the settings. */
    fun onResume() {
        val current = stage
        if (current is VoiceCallStage.Gate && (current.stage == VoiceCallGateStage.NeedPermission || current.stage == VoiceCallGateStage.PermissionDenied) && micGranted()) openCall()
    }

    /** Collapse: The call page exits the page stack. If the call is still alive, continue the call (front-end service keep-alive); if it fails without retrying, it will end with Ended; if it has ended, it will be torn down directly. */
    fun collapse() {
        when (val current = stage) {
            is VoiceCallStage.Gate -> stage = null
            is VoiceCallStage.InCall -> {
                hidePage()
                when (current.call.session.state.value) {
                    is VoiceCallState.Ended -> {
                        // Final call discarded: release audio route (state wired, end, etc.)
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    is VoiceCallState.Failed -> {
                        // Failed not to try to close directly: to close the terminal and to remove the page (end alone, no pages, user has to click again)
                        current.call.session.end(EndReason.Hangup)
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    else -> Unit
                }
            }
            null -> Unit
        }
    }

    /**
     * The mission card on the page was ordered: the call went on, the "run" of the mission was opened on the page and returned from there to the page;
     * If the task has not started yet (queued) and cannot be found, it will return to the session in which that task was opened.
     */
    fun openTask(taskId: String, phase: DeskTaskPhase) {
        val run = VoiceCallTaskLink.runFor(phase, deps.liveRun(taskId)) { deps.turns(taskId) }
        if (run == null) deps.openConversation(taskId) else deps.openRun(run)
    }

    /**
     * The host is about to leave: hang up the unfinished call and release the audio routing, and write NonCancellable in close.
     * When the host is destroyed, the LaunchedEffect monitoring session status in [VoiceCallHost] has been canceled and Ended cannot be received.
     * Audio routing can only be released here, otherwise the hot-plug callback and communication device coverage will remain until the end of the process.
     */
    fun teardown() {
        val current = stage as? VoiceCallStage.InCall ?: return
        // Each step is a separate one: session.end without passing through the circuit release and role area /
        runCatching {
            if (current.call.session.state.value !is VoiceCallState.Ended) current.call.session.end(EndReason.Hangup)
        }
        runCatching { current.call.audioRoute.end() }
        stage = null
        cancelCallScope()
        // The status collection was also lost after the page was destroyed: write back here to go to the bottom
        // close is idempotent and NonCancellable, has been written without duplication, and has been written even if the domain is canceled.
        val session = current.call.session
        val transcript = current.call.transcript
        // It must be on a longer-than-page field: teardown only triggers when the combination is destroyed, and deps.scope is being cancelled
        // There, the launch function is not executed and join will be thrown away because the parent domain is cancelled
        deps.appScope.launch {
            session.awaitFinished()
            transcript.close()
        }
    }

    private fun openCall() {
        // The old one is replaced by a new one: the first one, the first one, releases its audio route
        (stage as? VoiceCallStage.InCall)?.let { runCatching { it.call.audioRoute.end() } }
        cancelCallScope()
        val standard = standard()
        val profile = if (standard) null else activeProfile()
        if (!standard && (profile == null || !profile.protocol.supportsInAppCall)) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        // The call then starts its session (received its front desk when stopping in the mission session); the mission and transliteration are below when there is no session.
        val conversation = VoiceCallConversation.pick(deps.conversationId(), deps.deskParent, deps.newConversation)
        // ♪ And the conversation is over ♪
        val transcript = VoiceCallTranscript(
            conversationId = { conversation },
            appendTurn = deps.appendTurn,
            writeScope = deps.appScope,
            recordCall = deps.recordCall,
        )
        val desk = deps.desks.desk(conversation)
        // This is the only page that starts with the blank; the entire conversation is on the chat page
        val feed = VoiceCallFeed()
        val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echoWindow)
        val executor = deps.desks.executor(conversation, gate)
        val bridge = VoiceDeskBridge(desk, executor, { currentRealtime }, ::deskReportSpeech, onSpoken = echoWindow::append)
        // The callback of the session needs to tell the session back (the typing result has been displayed): declare it first and build it below
        lateinit var session: VoiceCallSession
        val idleMinutes = VoiceModelEnvironment.get(deps.context).catalog.state.value.selections.idleMinutes
        val callScope = CoroutineScope(SupervisorJob(deps.scope.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.Default)
        this.callScope = callScope
        session = VoiceCallSession(
            scope = callScope,
            audio = AndroidVoiceCallAudio(deps.context),
            foregroundResumed = deps.foregroundResumed,
            connect = connect@{
                if (standard) {
                    return@connect try {
                        cascade.open(
                            CallUse.InApp,
                            DeskPrompt.user(spoken = true, persona = deps.persona(), toolIndex = DeskToolIndex.text),
                            DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
                            language = null,
                            prior = deps.turns(conversation),
                            background = deps.desks.background(conversation),
                            meter = deps.meter(conversation),
                        ).also { currentRealtime = it }
                    } catch (e: VoiceModelError) {
                        throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
                    }
                }
                val profile = profile!!
                val credentials = activeCredentials(profile)
                    ?: throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
                // The real-time model does not have a background note for each round: the taskboard and related memory are placed in the instructions at the beginning (remember is retrieved once in the last sentence of the session)
                // Subsequent changes will be reported and read to it by the front desk.
                val board = deps.desks.background(conversation).opening(deps.turns(conversation)).orEmpty().take(MAX_OPENING_BOARD_CHARS)
                VolcRealtimeClient(endpoint = profile.endpoint).connect(
                    credentials,
                    VolcRealtimeConfig(
                        systemPrompt = board,
                        speaker = profile.speaker,
                        model = profile.model,
                        agentTools = true,
                        protocol = profile.protocol,
                        deskPersona = deps.persona(),
                    ),
                ).also { currentRealtime = it }
            },
            greeting = tr(R.string.voicecall_greeting),
            echoWindow = echoWindow,
            // How long has it been since we've had the minutes in "Telephones"?
            idleMs = idleMinutes.takeIf { it > 0 }?.let { it * 60_000L },
            idleCue = VOICECALL_IDLE_CUE,
            idleLine = tr(R.string.voicecall_idle_line),
            requestGate = gate,
            onDeskCall = { callId, name, args ->
                callScope.launch {
                    val result = bridge.onFunctionCall(callId, name, args)
                    startedTask(result)?.let(transcript::onTask)
                }
            },
            onTypedText = { text ->
                callScope.launch {
                    // Real-time session does not contain text: the type type is given as a task, and the result is in this sentence
                    val result = bridge.dispatchTyped(text)
                    startedTask(result)?.let(transcript::onTask)
                    typedDeskResult(result).let {
                        transcript.onAssistant(it)
                        feed.onAssistant(it)
                    }
                    session.onLocalReply()
                }
            },
            onUserTranscript = { text, isFinal ->
                feed.onUser(text, isFinal)
                if (isFinal) transcript.onUser(text)
            },
            onAssistantTranscript = { text, isFinal ->
                feed.onAssistant(text)
                if (isFinal) transcript.onAssistant(text)
            },
            onAssistantDraft = feed::onAssistantDraft,
        )
        // Service denied second call when an active session is in place: destroy the new session immediately and not allow it to take up audio
        val attached = runCatching { deps.attachService(session) }.getOrElse {
            session.end(EndReason.Hangup)
            return
        }
        if (!attached) {
            session.end(EndReason.Hangup)
            return
        }
        // The call is still alive, and when it's over, the chat pages are back and the report is not in the bottom
        callScope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.attachWhileLive(session.state)
            // It's the next thing you know
            if (this@VoiceCallController.callScope === callScope) currentRealtime = null
        }
        // The front desk taskboard goes into the conversation stream: one card per mission, progress plus steps; the mission moves forward and counts new elements in the call, and the time is recounted silently
        callScope.launch {
            desk.active.collect {
                feed.onTasks(it)
                session.onActivity()
            }
        }
        val busy = desk.active
            .map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(callScope, SharingStarted.Eagerly, false)
        stage = VoiceCallStage.InCall(
            VoiceCallHolder(session, busy, VoiceCallAudioRoute(deps.context), transcript, feed, deps.screens, deps.frames, conversation),
        )
        showPage()
    }

    /** The starting or queued task number in the dispatch result; other results are null. */
    private fun startedTask(result: kotlinx.serialization.json.JsonObject): String? {
        val status = (result["status"] as? JsonPrimitive)?.content
        if (status != "started" && status != "queued") return null
        return (result["task_id"] as? JsonPrimitive)?.content
    }

    private companion object {
        /** The maximum number of words that can be placed in the task board and memory in the real-time session opening instructions (there is an upper limit on the total length of the instructions). */
        const val MAX_OPENING_BOARD_CHARS = 4_000
    }
}

/** The production dependencies of the call page; they are all functions, and the host (the layer where ChatScreen is located) is filled in according to the App container. */
class VoiceCallDeps(
    val context: android.content.Context,
    val scope: CoroutineScope,
    /** Application-level scope (longer-lived than the page): Use it as a finishing touch if the page still needs to be run after it is destroyed. */
    val appScope: CoroutineScope,
    val profile: () -> CallVoiceProfile,
    val credentials: (String) -> VolcRealtimeCredentials?,
    val foregroundResumed: StateFlow<Boolean>,
    /** The foreground of each session: the one that initiates the session after the call. */
    val desks: DeskRegistry,
    val conversationId: () -> String?,
    /** When no conversation is initiated (the chat page is a blank new conversation, opened directly from the capsule), it occupies a conversation, and the chat page also stops at this one; its number is returned. */
    val newConversation: () -> String,
    /** Which foreground session the task session sent by the front desk belongs to; if it is not a task session, it is null. */
    val deskParent: (String) -> String? = { null },
    /** An existing round of a conversation, the standard mode opens with the thinking model connected to the previous text. */
    val turns: (String) -> List<ChatTurn>,
    val appendTurn: suspend (String, ChatTurn) -> Unit,
    /** Keep a call record for the session (one when connected, and completed when hung up). */
    val recordCall: suspend (String, com.wangzan101.ultronpro.chat.ConversationCall) -> Unit = { _, _ -> },
    val attachService: (VoiceCallSession) -> Boolean,
    /** The personality (title and personality level) used by the front desk at the moment, taken once each time the call is connected. */
    val persona: () -> DeskPersona = { DeskPersona() },
    /** Open a session (click the task card and enter its session when the task is not running yet). */
    val openConversation: (String) -> Unit = {},
    /** Opens a run-in "run" on the page; returns from that page back to the page. */
    val openRun: (runId: String) -> Unit = {},
    /** The call record of a session ([com.wangzan101.ultronpro.chat.ConversationCall]), updated as soon as it is written. */
    val calls: (String) -> kotlinx.coroutines.flow.Flow<List<com.wangzan101.ultronpro.chat.ConversationCall>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    /** Go to the beginning of the conversation and call in the chat page (click on one in the call history). */
    val openCallRecord: (conversationId: String, callId: String) -> Unit = { _, _ -> },
    /** This task (session number) is running at the moment; if it is not running, it is null. */
    val liveRun: (String) -> String? = { null },
    /** There is a virtual screen or web page task session at the moment. */
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** The real-time picture of the screen for this task (session number); if it is not running, it is null. */
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** Conversation usage meter; standard mode calls are counted against this conversation. */
    val meter: (String) -> com.wangzan101.ultronpro.core.model.usage.ConversationMeter? = { null },
)

/** Call controller: The host ([VoiceCallHost]) and the call page ([VoiceCallScreen]) share this one, placed outside the navigation. */
@Composable
fun rememberVoiceCallController(deps: VoiceCallDeps): VoiceCallController {
    val context = LocalContext.current
    return remember(deps) {
        VoiceCallController(
            deps,
            micGranted = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            },
            micPermanentlyDenied = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
                    MicDenial.Call.blocked(context)
            },
            markMicDenied = { MicDenial.Call.record(context, denied = true) },
        )
    }
}

/**
 * The host of the call (placed outside the navigation, always there): follow the changes of [openSignal] to start (or return to) the call; the three buttons of the access control, permission receipt,
 *Go back to the front desk and check again that everything has been answered. The call page itself is a page in the page stack ([VoiceCallScreen]), and [showPage]/[hidePage] connects to navigation.
 * The host does not sense the presence of the foreground service - keepaliveness is a matter of the service, here we only look at the session status.
 */
@Composable
fun VoiceCallHost(
    controller: VoiceCallController,
    openSignal: Int,
    onGoConfigure: (VoiceCallGateStage) -> Unit,
    showPage: () -> Unit,
    hidePage: () -> Unit,
) {
    val context = LocalContext.current
    SideEffect {
        controller.showPage = showPage
        controller.hidePage = hidePage
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onPermissionResult(granted)
    }
    LaunchedEffect(openSignal) { if (openSignal > 0) controller.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onResume() }
    DisposableEffect(controller) { onDispose { controller.teardown() } }

    // State of the call forward: take over the no-di route and write down this route, restore the route and write back the transfer and call records (NonCancellable in close)
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    LaunchedEffect(call) {
        if (call == null) return@LaunchedEffect
        call.session.state.collect { state ->
            when (state) {
                is VoiceCallState.Active -> {
                    call.audioRoute.begin()
                    call.transcript.onConnected(state.startedAt)
                }
                is VoiceCallState.Failed -> call.audioRoute.end()
                is VoiceCallState.Ended -> {
                    call.audioRoute.end()
                    call.transcript.close(state.reason.wire)
                }
                else -> Unit
            }
        }
    }

    val gate = controller.stage as? VoiceCallStage.Gate ?: return
    VoiceCallGate(
        gate.stage,
        onRequestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) },
        onOpenSettings = {
            context.startActivity(appDetailsIntent(context))
        },
        onGoConfigure = {
            controller.collapse()
            onGoConfigure(gate.stage)
        },
        onCollapse = controller::collapse,
    )
}

/**
 * Pages in the booth: this is the only page. Return keys, left tops, are all back pages (the call goes on, the other pages have the "Playing" on top);
 * Pointcards open "run" on them and return here. [onGone] is navigating when there is no call to play (process re-engineering, call has been removed).
 */
@Composable
fun VoiceCallScreen(controller: VoiceCallController, onGone: () -> Unit) {
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    if (call == null) {
        LaunchedEffect(Unit) { onGone() }
        return
    }
    BackHandler { controller.collapse() }
    val deps = controller.deps
    val calls by remember(call) { deps.calls(call.conversationId) }.collectAsState(emptyList())
    VoiceCallPage(
        call,
        onCollapse = controller::collapse,
        onOpenTask = { controller.openTask(it.taskId, it.phase) },
        calls = calls,
        onOpenRecord = { deps.openCallRecord(call.conversationId, it) },
    )
}
