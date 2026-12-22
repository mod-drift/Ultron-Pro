package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.run.trace.RunTrace
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.tag
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.prompt.PromptVersion
import com.wangzan101.ultronpro.core.tool.parseArgs
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionOutcome
import com.wangzan101.ultronpro.core.action.ActionRecorder
import com.wangzan101.ultronpro.core.action.OutwardPacing
import com.wangzan101.ultronpro.core.action.ApprovalSettings
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.action.FollowUp
import com.wangzan101.ultronpro.core.action.Origin
import com.wangzan101.ultronpro.core.action.Presented
import com.wangzan101.ultronpro.core.action.Refusals
import com.wangzan101.ultronpro.core.device.access.AppAccessDenied
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.learn.knowledge.AppKindLookup
import com.wangzan101.ultronpro.core.learn.knowledge.ChannelFacts
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.ProfileEntry
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.proactive.ObservedContext
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.RunEventBus
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.Interaction
import com.wangzan101.ultronpro.core.run.LocalInteraction
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.tool.HandBack
import com.wangzan101.ultronpro.core.tool.HandBackOutcome
import com.wangzan101.ultronpro.core.tool.Outcome
import com.wangzan101.ultronpro.core.tool.AskPort
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.learn.replay.RouteMatcher
import com.wangzan101.ultronpro.core.screen.map.ScreenMapStore
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.ZoneId
import com.wangzan101.ultronpro.core.screen.user.UserScreenSource

/** Take another look after finishing the batch: the content and the screen are at the same time. */
internal fun batchViewNote(content: String) = Feedback.format("batch_view_note", "screen" to content)

/** After the progress block is taken out, the remaining text remains as a helper message; the call and its private data are retained as is. */
internal fun cleanReplyParts(parts: List<Part>, text: String): List<Part> {
    var textWritten = false
    return parts.mapNotNull { part ->
        if (part !is Part.Text) part else if (textWritten) null else {
            textWritten = true
            Part.Text(text).takeIf { text.isNotEmpty() }
        }
    }
}

private val MEMORY_VERBS = setOf(Verb.MemorySearch, Verb.MemorySave, Verb.MemoryEdit)
/** Check local memory and skill data, and records of previous rounds: these calls will not open the app or website, and are not considered actions. */
private val DISCUSSION_LOOKUP_VERBS = setOf(Verb.MemorySearch, Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.HistoryRead, Verb.NoticesRead)

/**
 * Drive the " Model Zip Tool" cycle, only for scheduling: ask the "[ModelCaller]" to the "[ActionExecutor]" portal
 * Determine reminders, suggestions and endings according to policies ([TurnPolicy], [StopRules], [StuckAdvice], [NoticePolicy]) → write them into history.
 * Ending: The reply without tool call is the final answer to the user (for verification, see [AnswerReview], the source is found in the evidence ledger by the code);
 * The text you write on call is a progress statement. It is not done. It is asked, and it is done by the user
 * ask_user, hand_to_user. Only empty replies (or replies truncated by the output limit) will be reminded, and only once.
 * Only the first tool call is executed in each round. The write operation is preceded by [gate] (it is suspended when the preconditions of the ability are not met, such as the mobile phone lock screen), and the guard conclusion is put into the guard field of the tool result.
 * Use setWaiting to report the reason before the gate is suspended ([TaskState.Held] given by the ability), and pass null when releasing;
 * During the waiting period, the status will be displayed to the outside world, and Running will be restored after the end.
 * The running process is handed over to [sink] with [RunEvent] (desensitized, large fields truncated), and the saved screen is handed over to [RunSink.media].
 */
class AgentLoop(
    internal val model: ChatModel,
    internal val tools: ToolDispatcher,
    internal val basePrompt: String,
    internal val maxSteps: Int = DEFAULT_MAX_STEPS,
    internal val gate: suspend (setWaiting: (TaskState?) -> Unit) -> Unit = {},
    internal val knowledge: KnowledgeStore? = null,
    /** The screen image (page structure) of each App; if it is null, it will not be injected. When entering an app with pictures, it will be given along with APP.md. */
    internal val screenMaps: ScreenMapStore? = null,
    sink: RunSink = RunSink.NONE,
    /** The installed App (package name, display name) is only used to select reference materials according to the task text; if it cannot be obtained, it will be processed as an empty list. */
    internal val installedApps: suspend () -> List<Pair<String, String>> = { emptyList() },
    /** Ask the system which App is responsible for a certain category (calculator, calendar...) on this mobile phone. Start selecting Apps (see [AppCandidates]); if it is null, only search by display name. */
    internal val appKinds: AppKindLookup? = null,
    /** Before the final answer is handed over, independent verification is requested based on risk (see [AnswerReview]); when it is null, only literal verification will be done (the product path must be given). */
    internal val verifier: Verifier? = null,
    /** Payment confirmation level; the independent execution path passes null and does not provide request_confirmation to the model. */
    internal val confirmations: ConfirmationGate? = ConfirmationGate(),
    /** Ask / Autonomous (if you switch to Autonomous in the middle, follow it from the next step); Default query. */
    internal val approvals: ApprovalSettings = ApprovalSettings.ASK,
    /** The time limit for waiting for the user to confirm the response, then press disagree; if it is null, keep waiting (testing). */
    confirmTimeoutMs: Long? = null,
    /** ULTRON-PRO owns its own package name: The writing operation on it does not work. */
    internal val selfPackage: String? = null,
    /** The time limit for waiting for the user to answer the follow-up question (ambiguous question between ask_user and before starting work); the timing is based on the clock of the coroutine scheduler, and virtual time is used in the test. */
    inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    /** The fact that the channel was chosen gave a line of "available channels" just at the beginning of the mission. */
    internal val channelFacts: (suspend () -> ChannelFacts)? = null,
    /** Speed up switch; fully off by default. */
    val flags: SpeedFlags = SpeedFlags.OFF,
    /** Event time and clock used for elapsed time; replaced with fake clock in test. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** Large and small model division of labor; only used when flags.lightSteps is turned on. */
    router: ModelRouter? = null,
    /** The model (lightweight model) used in the planning task stage ([stages]); null uses the main model. */
    internal val stagePlanner: ChatModel? = null,
    /** Route matching for experience replay; only used when flags.replay is turned on. */
    routes: RouteMatcher? = null,
    /** Skill directory (including personal skills); all skills are listed at the beginning of the task, and several App/site knowledge indexes are given according to the target. No index will be given when null or [recommendSkills] is off. */
    internal val skills: GuideCatalog? = null,
    internal val recommendSkills: Boolean = true,
    /** Memory; when it is null (or the main switch is turned off), no retrieval, no injection, and no memory_* tools are provided. */
    internal val memory: MemoryStore? = null,
    /** The local time in the runtime state is written according to this time zone. */
    internal val zone: ZoneId = ZoneId.systemDefault(),
    /** Retry when the model call encounters a temporary failure (current limiting, 5xx, network). */
    retry: RetryPolicy = RetryPolicy(),
    /** Replies without calls are accepted when asked once before the final answer (see [BeforeAccept]); accepted by default. The last round after the number of steps is used up is not asked. */
    internal val beforeAccept: suspend (answer: String) -> BeforeAccept = { BeforeAccept.Accept },
    internal val interaction: Interaction = LocalInteraction,
    internal val profileSnapshot: List<ProfileEntry> = emptyList(),
    internal val autonomous: Boolean = false,
    /** The active ability is saved from the notification and is qualified to be brought into this mission (see [com.wangzan101.ultronpro.core.proactive.ObservedContext]); if not null. */
    internal val observed: String? = null,
    /** Supplementary notes (background and sorting) to the front desk assignments; text in ULTRON-PRO, not in the original user ([utterances]). No null. */
    internal val deskNote: String? = null,
    /** The user in the live front-office conversation said that it was only a quote ( "Remember that address") for memory, skills, not the context. */
    internal val deskWords: List<String> = emptyList(),
    /** The initial mini application index (see [com.wangzan101.ultronpro.core.miniapp.MiniAppIndex]), which is taken by the caller according to the source; if not, it is null. */
    internal val miniapps: String? = null,
    /** The interactive interface enables visible text flow; evaluation and background calls maintain the original request format. */
    internal val streamReplies: Boolean = false,
    /** The screen sent by the user in this conversation (see [UserScreenTurns]); if not, the line with the screen is given to the model as it is. */
    internal val userScreens: UserScreenSource? = null,
    /** The evaluation can retain the old closing verification; the interactive product observes the results from the execution process, and the closing only sorts out the sources. */
    internal val reviewFinalAnswer: Boolean = true,
    /** The interval between two consecutive external actions (send, submit) on the same website or App; the default is not equal. */
    internal val outwardPacing: OutwardPacing = OutwardPacing.Off,
    /** The backup chain of the main model. */
    internal val modelFallbacks: List<ChatModel> = emptyList(),
    internal val trace: RunTrace? = null,
    /** Plug-in prompt word hook: The assembled system prompt word is sent before the model; when it is null, it is sent as it is. */
    internal val promptTransform: (suspend (String) -> String)? = null,
    /** The personality used in this round (name·revision number); is only written into the running record and does not participate in prompt word assembly. No personality is null. */
    internal val personaLabel: String? = null,
    internal val stages: TaskStages? = null,
) {
    init {
        require(maxSteps > 0) { "maxSteps must be positive" }
        // Only when you're on the backplay can you pick up the target element and anchor before writing
        tools.captureTargets = flags.replay
        tools.observeMcpCalls(::showMcpCall)
    }

    /** Running records: written in order of cause and effect (see [RecordOrder]). */
    val events = RunEventBus().also { bus ->
        bus.subscribe(sink)
        trace?.let { bus.subscribe(it) }
    }
    internal val sink = RecordOrder(events).also { order ->
        // Every observation in the evidence book goes into the running record (after reading the results of the call it made)
        tools.observer = { record { order.observed(RunEvent.Observed.of(it)) } }
    }

    internal val caller = ModelCaller(model, tools, router, flags, retry, ::emit, ::now, autonomous, trace, modelFallbacks)
    /** Context generator for this task (shell, budget, given references). */
    internal var ctx = ContextBuilder()
    /** The screen sent by the user in this task (built at the start). */
    internal var screens: UserScreenTurns? = null
    /** This time the original words look like when they are given to the model (replaced with instructions when using the screen, see [UserScreenTurns]); it is null before it starts. Determine the outcome and retrieve memory by clicking it to read. */
    @Volatile var taskText: String? = null
        internal set
    /**
     * The last sentence (opening words or plug-ins) that the user typed this time is in [ownWords]; the last sentence is followed when the plug-in is not typed (screened, only word selected).
     * Click this for language prompts and language check of answers; citations for memory and skills are collected as [UserWords.said] (you will also recognize what he quoted as what you said).
     */
    internal var latestWords = ""

    internal val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()

    @Volatile internal var usedMemory: List<String> = emptyList()
    /** The entry number listed in the memory block of this task; read after the task ends. */
    val usedMemoryIds: List<String> get() = usedMemory

    /** The mission started without the "from the notice" paragraph; read after the mission (not automatically extracting memories, not reading the running records, and also knowing). */
    val carriedObserved: Boolean get() = observed != null

    /** The ability groups really used in this mission (recorded in this round and pre-expanded at the beginning of the next round); read after the mission ends. */
    val usedGroups: Set<String> get() = tools.used

    /** What the user said this time (used for citation verification of memory_save and skill_save); collected as soon as it is given, only in memory and cleared at the beginning of each task. */
    internal val utterances get() = tools.utterances

    internal val user = UserExchange(tools, confirmations, confirmTimeoutMs, inputTimeoutMs, { utterances }, { _state.value = it }, ::emit, ::now)
    /** The current agreement of the self-tool: the path to be answered by the user, the same tool, etc., is not divided into two steps. */
    internal val askPort = object : AskPort {
        override suspend fun awaitAnswer(prompt: String, options: List<String>?) = user.awaitAnswer(prompt, options)
    }
    init { tools.ctx.ask = askPort }
    internal val replay = routes?.let { RouteReplay(it, tools, ::awaitGate, { r -> gateState = r; _state.value = r }, ::emit, clock) }

    @Volatile internal var job: Job? = null
    /** The interface state restored after locking the screen/taking away the level (current step, batch or playback). */
    @Volatile internal var gateState: TaskState = TaskState.Idle
    @Volatile internal var cancelRequested = false
    /** The step at which the request is interrupted; later late streaming text will no longer be displayed. */
    @Volatile internal var interruptedStep = 0
    /** The handwritten text of the call immediately before the answer (see [AnswerCarry]); subsequent calls will be cleared without writing the text. */
    @Volatile internal var carriedBody: String? = null
    /** What the user said in the previous rounds of this dialogue is only for the verifier to understand and ask; it does not include anything about the work model. */
    internal var earlierGoals: List<String> = emptyList()
    /** The ending of this run; the route count will be used after the ending is determined ([noteOutcome]). */
    @Volatile internal var lastEnd: TaskState? = null
    /** This run has been performed: tools other than access (memory, knowledge, skills, history, notifications) have been used, or playback has been performed along the route. The pure question and answer is false, and the ending will be decided based on this whether to judge the ending. */
    @Volatile var handsOn: Boolean = false
        private set
    internal val review = AnswerReview(tools, verifier, ::emit, ::now)
    /** The screen number saved in each step of this task (step → number), the source of the answer clicks it to attach the screen. */
    internal val media = mutableMapOf<Int, MutableList<Int>>()
    /** The answers to this task have been returned once because they were not correct during verification; if they are not correct again, they will be marked as unconfirmed and handed over, and will not be returned again. */
    internal var gapsNudged = false
    internal var provenance = RunProvenance()
    /** Whether this run can be done according to the learned route first (see [RunSpec.replay]). */
    internal var replayAllowed = true
    val activeAsk: Delivery.Ask? get() = user.activeAsk

    /** New entrance: Interruption and control in the same conversation are entered through [inbox]; the old entrance continues to use the same execution path. */
    suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState {
        return runInternal(spec.goal, spec.priorTurns, inbox, spec.provenance, spec.threadId, replayRoutes = spec.replay)
    }

    suspend fun run(task: String, priorTurns: List<Turn> = emptyList()): TaskState =
        runInternal(task, priorTurns, null, RunProvenance(), "local")

    internal suspend fun runInternal(
        task: String, priorTurns: List<Turn>, inbox: RunInbox?, runProvenance: RunProvenance, threadId: String,
        replayRoutes: Boolean = true,
    ): TaskState {
        cancelRequested = false
        provenance = runProvenance
        replayAllowed = replayRoutes
        user.begin(threadId, runProvenance, interaction)
        inbox?.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?) = user.answerInput(text, askId)
            override suspend fun confirm(choice: ConfirmChoice, askId: String?) = user.answerConfirmation(choice, askId)
            override suspend fun handBack(result: HandBack, askId: String?) = user.resumeAfterTakeover(result, askId)
            override fun cancel() = this@AgentLoop.cancel()
        })
        caller.reset(basePrompt)
        caller.promptTransform = promptTransform
        // Agreed to be valid only for one mission
        confirmations?.reset()
        utterances?.clear()
        emit(RunEvent.TaskStarted(now(), Redactor.text(task), model.name,
            origin = runProvenance.origin.takeIf { it != RunOrigin.Ui }?.name?.lowercase(),
            stepLimit = maxSteps.takeIf { it != Int.MAX_VALUE }))
        // Personality after TaskStarted, timeline reads "Who used at the beginning"; no personality does not write
        personaLabel?.let { emit(RunEvent.State(now(), "persona", it)) }
        var end: TaskState? = null
        replay?.reset()
        lastEnd = null
        handsOn = false
        try {
            end = runLoop(task, priorTurns, inbox)
            lastEnd = end
            return end
        } catch (e: CancellationException) {
            end = TaskState.Cancelled
            throw e
        } finally {
            tools.taskEnded()
            emit(ended(end))
            inbox?.close()
        }
    }

    internal suspend fun runLoop(task: String, priorTurns: List<Turn>, inbox: RunInbox?): TaskState {
        val end = try {
            coroutineScope {
                // Interpolated signal is installed in the whole operating context: the waiting for things to be removed or lost ends early (see waitOrSteer)
                val body = async(inbox?.signal ?: EmptyCoroutineContext) { loop(task, priorTurns, inbox) }
                job = body
                if (cancelRequested) body.cancel()
                body.await()
            }
        } catch (e: CancellationException) {
            if (!cancelRequested) throw e
            TaskState.Cancelled
        } finally {
            job = null
            user.clear()
            confirmations?.reset()
        }
        _state.value = end
        return end
    }

    /** Write operation before [gate]: display the waiting reason externally during the suspension, and restore [gateState] after the end. */
    internal suspend fun awaitGate() {
        try {
            gate { waiting ->
                _state.value = waiting ?: gateState
                if (waiting != null) emit(waitingEvent(waiting))
            }
        } finally {
            _state.value = gateState
        }
    }

    /**
     * Called after the submitted answer passes the outcome ([OutcomeJudge]): the completed route will be played back and only one success will be recorded when it is completed ([LearnGate]).
     * Failed and canceled tasks are not judged and do not need to be called; if they are not called, success will not be recorded.
     */
    suspend fun noteOutcome(outcome: RunOutcome) {
        val end = lastEnd ?: return
        replay?.noteResult(end, outcome)
    }

    /** Hands over the ending of the handover; the ending is handed to the model as the result of the hand_to_user tool. */
    suspend fun resumeAfterTakeover(result: HandBack) = user.resumeAfterTakeover(result)

    /** Old handover method: always counted as complete; when [note] is [USER_FINISHED_NOTE], it means that the user said it has been completed by himself. */
    suspend fun resumeAfterTakeover(note: String) =
        resumeAfterTakeover(HandBack(HandBackOutcome.complete, userFinished = note == USER_FINISHED_NOTE))

    /** Answer follow-up questions; return false when there are no waiting questions (timed out, answered), and the interface will tell the user that the answer is late. */
    suspend fun answerInput(text: String): Boolean = user.answerInput(text)

    fun cancelInput(askId: String): Boolean = user.cancelInput(askId)

    suspend fun answerConfirmation(approved: Boolean) = answerConfirmation(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny)

    suspend fun answerConfirmation(choice: ConfirmChoice) = user.answerConfirmation(choice)

    fun cancel() {
        cancelRequested = true
        job?.cancel()
    }

    internal data class LoopOpening(
        val task: String,
        val priorTurns: List<Turn>,
        val screen: UserScreenTurns.Rendered?,
        val context: Message?,
        val memoryMessage: String?,
    )

    internal data class LoopHistory(val messages: MutableList<Message>, val labels: Map<String, String>)

    /** The tool list currently given to the model and its system prompt word: change together when expanding a new group, and remain unchanged if not expanded. */
    internal inner class ToolOffer {
        private var openGroups = tools.expanded
        private val extra = listOfNotNull(BatchRunner.spec(tools.batchable()).takeIf { flags.batchSteps })
        var current = emptyList<ToolSpec>()
            internal set

        private fun keep(spec: ToolSpec): Boolean {
            val verb = tools.verb(spec.name)
            return (confirmations != null || verb != Verb.RequestConfirmation) && (memory != null || verb !in MEMORY_VERBS)
        }

        fun recordPromptVersion(): List<String> {
            // The text of the hint is as if it were extended to each group: the same version of the hint does not differ from the group of phrases that were launched this time
            val everything = tools.offeredNow(extra, all = true).filter(::keep)
            emit(RunEvent.PromptVersion(now(), PromptVersion.of(SystemPrompt.assemble(basePrompt, tools.promptSections(everything, all = true)), everything)))
            return everything.map { it.name }
        }

        // Before each query on the model: tools and system hints are replaced when new groups are launched; no change without expansion
        fun refresh() {
            val offer = tools.offeredNow(extra).filter(::keep)
            if (offer == current) return
            current = offer
            caller.systemPrompt = SystemPrompt.assemble(basePrompt, tools.promptSections(current))
            (tools.expanded - openGroups).forEach { emit(RunEvent.State(now(), "tools_opened", it)) }
            openGroups = tools.expanded
        }
    }

    internal suspend fun loop(raw: String, rawPrior: List<Turn>, inbox: RunInbox?): TaskState {
        openingMarks = mutableListOf("start" to now())
        val opening = prepareOpening(raw, rawPrior)
        openingMark("opening")
        val task = opening.task
        // Starts ahead: the last round of used groups, and this time, it's gonna be useful
        tools.preload(task, opening.priorTurns.lastOrNull()?.groups.orEmpty()).forEach { emit(RunEvent.State(now(), "tools_preloaded", it)) }
        val offer = ToolOffer()
        val allToolNames = offer.recordPromptVersion()
        offer.refresh()
        openingMark("tools")
        val guards = OperationGuards(maxSteps)
        val recorder = ActionRecorder(sink, clock, saveScreen = { id, png -> sink.media(id, png) })
        val executor = ActionExecutor(tools, guards, confirmations, gate = ::awaitGate, recorder = recorder, offScreen = tools.offScreenGuard(), approvals = approvals,
            provenance = provenance,
            selfPackage = selfPackage, autonomous = autonomous, pacing = outwardPacing, onScreenAction = stages?.let { it::action })
        media.clear()
        gapsNudged = false
        interruptedStep = 0
        carriedBody = null
        // It generates context other than the user's original language: unified shell, unified budget
        ctx = ContextBuilder(ContextBudget.forWindow(model.capabilities.contextTokens), zone = zone)
        val (history, labels) = prepareHistory(opening)
        return LoopSession(opening, offer, allToolNames, guards, recorder, executor, history, labels, inbox).run()
    }

    /** The state shared by model rounds and tool execution in a run; each suspend phase manages its own temporary amount. */
    internal inner class LoopSession(
        private val opening: LoopOpening,
        private val offer: ToolOffer,
        private val allToolNames: List<String>,
        private val guards: OperationGuards,
        private val recorder: ActionRecorder,
        private val executor: ActionExecutor,
        private val history: MutableList<Message>,
        private val labels: Map<String, String>,
        private val inbox: RunInbox?,
    ) {
        private val task = opening.task
        private var note = ""
        private var emptyNudged = false
        private var progressOnlyTurns = 0
        private var truncatedCallTurns = 0
        // Reconciling material is available only when the tool is transferred; payment is given to the user as is release to the outsider, and additional verification is requested for the answer
        private var acted = false
        private var paymentHandedOver = false
        // Users answered queries, but nothing else: this is when you have to answer, and you have to do it once (see [owedFollowUp])
        private var answered: String? = null
        private var followUpNudged = false
        private var resultReadNudged = false
        private var languageNudged = false
        // The text-out-text response was returned once (see [LeakedToolCall]); the tool was recalculated after normal adjustments
        private var leakNudged = false
        // The last call that resulted in a change was described as a change (the tool states in the result that committed is a small application, a booking or cancellation, a memory writing, a change of timing and a ULTRON-PRO setting) and has not failed to call.
        // The end_not_done is mostly "end of the line": "The mission is done, and no failure is required." The mission is not done
        private var changeWentThrough = false
        private var endQuestioned = false
        private fun facts() = ReviewFacts(acted, paymentHandedOver || recorder.outwardActs > 0, recorder.lastChangeMark?.let { !tools.readSince(it) } == true)
        // Each site on the web site only finds knowledge by domain name once at first entry
        private val visitedSites = mutableSetOf<String>()

        // Where the task is at the moment (App, site...); it is given by the capability side according to the result of each call
        private var place: Place? = null
        private var stuck = StuckState()
        private var lastProgressVersion = guards.progressVersion
        private fun stuckAdvice(verdicts: List<GuardVerdict>, typed: String?): String? {
            val version = guards.progressVersion
            val (next, advice) = StuckAdvice.next(stuck, StuckInput(verdicts, typed, place?.name, version != lastProgressVersion))
            lastProgressVersion = version
            stuck = next
            return advice
        }
        private val track = StepTrack()
        private val eachLoop = EachLoopDetector()
        private val progress = TaskProgressTracker(::now, ::emit)
        private var firstToolStep: Int? = null
        private val newData = NewDataTracker()
        private fun acceptProgress(parsed: CompletionPlanBlock.Extracted, step: Int) = progress.acceptParsed(parsed, step)

        suspend fun run(): TaskState {
            replayOpening()
            openingMark("replay")
            for (step in 1..maxSteps) {
                val end = runStep(step)
                if (end != null) return end
            }
            appendSteers(history, inbox)
            offer.refresh()
            return finalTurn(task, history, offer.current, maxSteps + 1, labels, place, recorder, facts(), inbox, progress)
        }

        private suspend fun replayOpening() {
            // Before the first model is called: do it with the right route, without changing the model; return the model if it is finished or not correct
            if (flags.replay && replayAllowed && replay != null) {
                replay.run(task, history, executor, ctx, track)?.let { place = it; acted = true; handsOn = true }
            }
        }

        private suspend fun runStep(step: Int): TaskState? {
            appendSteers(history, inbox)
            if (maxSteps != Int.MAX_VALUE) TurnPolicy.beforeStep(TurnSnapshot(step, maxSteps))?.let { history += ctx.notice(it.source, it.text) }
            appendRuntimeState(history, place, labels, step, progress.pending(step, afterFirstTool = firstToolStep == step - 1))
            _state.value = TaskState.Running(step, note, progress = progress.state(step))
            offer.refresh()
            var asked = now()
            // It takes time to start before user control is returned: the time of manual takeover does not count as the start
            reportOpening()
            tools.manualControl?.awaitAutomatic()
            val controlVersion = tools.manualControl?.version
            val routed = try {
                routedOrRedirect(inbox, history, offer.current, track, step, { asked = it }, previewFor(step))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return StopRules.modelFailed(e)
            }
            if (routed == null) {
                keepInterrupted(history, inbox, step)
                return null
            }
            tools.manualControl?.awaitAutomatic()
            if (controlVersion != tools.manualControl?.version) {
                history += ctx.notice("manual_control", "The screen changed. Read the current screen and reconsider the next step; the earlier proposed action was not executed.")
                return null
            }
            val (reply, used) = routed
            val rawText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
            val parsed = CompletionPlanBlock.extract(rawText)
            parsed.stage?.let { stages?.reported(it) }
            acceptProgress(parsed, step)
            val text = parsed.text
            val cleanParts = cleanReplyParts(reply.parts, text)
            history += Message(Role.Assistant, cleanParts, Author.UltronPro).also { caller.noteReply(it, used, reply.usage) }
            val calls = ReplyCalls(reply.parts) { acceptProgress(it, step) }
            note = text.ifEmpty { calls.action?.name ?: note }
            val tool = calls.action?.name
            val reason = calls.action?.let { tools.callReason(it.name, parseArgs(it.argsJson)) }
            val retryWaitMs = caller.lastRetryWaitMs
            val repliedAtMs = now()
            val latencyMs = repliedAtMs - asked - retryWaitMs
            // The word on call is a progress statement, first used in the real time line on the interface
            val narration = text.takeIf { !calls.isEmpty && it.isNotEmpty() }
            _state.value = TaskState.Running(step, note, tool, progress = progress.state(step), reason = reason, narration = narration,
                preview = text.takeIf { streamReplies && calls.isEmpty && it.isNotEmpty() })
            // Called responses and so on, so that you can finish the record: see if the port has reported the password box
            fun recordReply(argsJson: String?) = emit(RunEvent.ModelReply(
                now(), step, RunEvent.clip(Redactor.text(text)), tool, argsJson,
                reply.usage?.inputTokens, reply.usage?.outputTokens, reply.usage?.cachedInputTokens, latencyMs,
                if (caller.recordRoles) used.name else null, if (caller.recordRoles) caller.roleOf(used) else null, retryWaitMs = retryWaitMs,
                group = caller.groupOf(used),
                repliedAtMs = repliedAtMs,
            ))

            val first = calls.action
            // The call in the response that was cut by the output ceiling may be in half: failure to execute, cutback error to re-enter the model; three consecutive times ending
            if (first != null && reply.stopReason == StopReason.MaxTokens) {
                recordReply(null)
                emit(RunEvent.State(now(), ReplyCalls.TRUNCATED_CALL, first.name))
                history += calls.truncated()
                if (++truncatedCallTurns >= 3) return StopRules.noAnswer()
                return null
            }
            truncatedCallTurns = 0
            return if (first == null) {
                handleAnswer(step, calls, text, reply.stopReason, ::recordReply)
            } else {
                handleTool(step, calls, first, reason, narration, ::recordReply)
            }
        }

        /** Reply without call: progress description, final answer, and various checks before handing it over. */
        private suspend fun handleAnswer(
            step: Int,
            calls: ReplyCalls,
            text: String,
            stopReason: StopReason,
            recordReply: (String?) -> Unit,
        ): TaskState? {
            if (!calls.isEmpty) {
                recordReply(null)
                history += calls.results()
                if (++progressOnlyTurns >= 3) return StopRules.noAnswer()
                return null
            }
            track.after(null, ok = false, guard = false, changed = null, recovery = false, app = null)
            recordReply(null)
            // When the model gives the final answer, the user in transit will receive the intervention before the answer is handed over.
            if (keepFinished(history, inbox)) return null
            // The half-stopping of empty responses, cut off by the output ceiling, is not an answer: once, once, that's all
            if (text.isEmpty() || stopReason == StopReason.MaxTokens) {
                val n = TurnPolicy.afterEmpty(emptyNudged, truncated = text.isNotEmpty()) ?: return StopRules.noAnswer()
                emptyNudged = true
                history += ctx.notice(n.source, n.text)
                return null
            }
            emptyNudged = false
            // The tool calls the original text (service does not resolve the call): not the answer. Back to the tool interface and re-call it once;
            // Then it ends without giving the user the mark as it is
            val leaked = LeakedToolCall.find(text, allToolNames)
            if (leaked != null) {
                if (leakNudged) return StopRules.toolCallAsText()
                leakNudged = true
                emit(RunEvent.State(now(), "tool_call_as_text", RunEvent.clip(leaked)))
                TurnPolicy.leakedToolCall(leaked).let { history += ctx.notice(it.source, it.text) }
                return null
            }
            // Users have just agreed or answered something, and then did nothing: remind them to do it or explain why they didn't do it; then check it as usual
            val owed = owedFollowUp(answered).takeIf { !followUpNudged }
            if (owed != null) {
                followUpNudged = true
                TurnPolicy.followUp(owed).let { history += ctx.notice(it.source, it.text) }
                return null
            }
            val before = beforeAccept(text)
            if (before is BeforeAccept.Continue) {
                history += ctx.notice(Feedback["before_accept_source"], before.note)
                return null
            }
            val currentFacts = facts()
            if (!reviewFinalAnswer && currentFacts.unreadChange && !resultReadNudged) {
                resultReadNudged = true
                history += ctx.notice("operation_result", "The result of the last action has not been read yet. Look at the current screen first to confirm the actual state, then answer; if it cannot be read, say so plainly.")
                return null
            }
            // The text of the reply is not the latest language of the user: return the entire paragraph and rewriting it; and hand it over again without rewriting it
            if (!languageNudged) {
                val mismatch = ReplyLanguage.mismatch(latestWords, text)
                if (mismatch != null) {
                    languageNudged = true
                    TurnPolicy.language(mismatch).let { history += ctx.notice(it.source, it.text) }
                    return null
                }
            }
            // The reply without a call is the final answer; the product path only sorts out the source.
            val result = conclude(task, text, step, currentFacts, history)
            if (result != null) {
                // There are some comments before handing over (when checking and sorting out the sources): don’t finish it, take it with you and continue working on it; if not, close the inbox, and the next words will be the next thing
                if (inbox?.closeUnlessSteered() == false) { keepFinished(history, inbox); return null }
                return result
            }
            return null
        }

        /** Reply with call: batch step, confirmation level, single step execution and final judgment after execution. */
        private suspend fun handleTool(
            step: Int,
            calls: ReplyCalls,
            first: Part.ToolCall,
            reason: String?,
            narration: String?,
            recordReply: (String?) -> Unit,
        ): TaskState? {
            emptyNudged = false
            leakNudged = false
            progressOnlyTurns = 0
            carriedBody = narration?.takeIf(AnswerCarry::isBody)
            acted = true
            if (tools.verb(first.name) !in DISCUSSION_LOOKUP_VERBS) handsOn = true
            if (firstToolStep == null) firstToolStep = step
            // And then I did something else: that's what happened
            answered = null

            if (stages != null && tools.verb(first.name) !in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser)) {
                stages.planIfNeeded(latestWords, stagePlanner ?: model)
            }
            trace?.toolStarted(step, first.name, first.id, now())
            val args = parseArgs(first.argsJson)

            // The one that the user just agreed to should be done separately: the batch is not approved, the blending is blocked, and consent may be used or invalidated
            if (((flags.batchSteps && first.name == DO_STEPS_TOOL) || tools.composite(first.name)) && confirmations?.hasGrant == true) {
                val content = fail("approved_step_first", APPROVED_STEP_FIRST).content
                history += calls.results(Part.ToolResult(first.id, content.toString(), isError = true))
                recordReply(if (first.name == DO_STEPS_TOOL) BatchRunner.redactArgs(first.argsJson) else Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                recorder.result(step, first.name, tools.verb(first.name), content, JsonObject(emptyMap()), null, null, 0, "model", first.id)
                track.after(tools.verb(first.name), ok = false, guard = false, changed = null, recovery = false, app = null)
                return null
            }
            if (flags.batchSteps && first.name == DO_STEPS_TOOL) {
                val end = batch(first, calls, history, offer.current, guards, executor, track, eachLoop, step, note, first.name, reason, narration, recordReply = recordReply,
                    app = { place = it }, steerWaiting = { inbox?.hasSteers() == true },
                    noteVerdicts = { s, sub, v ->
                        // Repeat input of the same message as a single step
                        val typed = StuckAdvice.typedText(tools.verb(s.tool), parseArgs(s.argsJson), sub?.content)
                        stuckAdvice(v, typed)
                    })
                if (end != null) return end
                if (progress.plan.complete) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.Completed)
                return null
            }

            val verb = tools.verb(first.name)
            val offScreen = tools.offScreen(first.name)
            val running = TaskState.Running(step, note, first.name, progress = progress.state(step), reason = reason, narration = narration)
            gateState = running
            var advice: String? = null
            var waitsForUser = false
            val action = executor.run(first, Origin.Model(step), object : FollowUp {
                override suspend fun resolve(exec: ToolExecution): ToolExecution? {
                    var e = exec
                    (e.outcome as? Outcome.Confirm)?.let { e = user.confirm(it, step, running) }
                    // Wait for the user (trace, take over): write down this reply before waiting for the call to be cancelled and keep it in the running records
                    waitsForUser = e.outcome is Outcome.Input || e.outcome is Outcome.Takeover
                    if (waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                    // The answer to the question (or timeout) is the result of the tool that was called, matching the call with the result
                    (e.outcome as? Outcome.Input)?.let { o ->
                        e = user.input(o, running)
                        if (e.content["ok"] == JsonPrimitive(true)) answered = o.prompt
                    }
                    // When it's returned, the end of the return is the result of the instrument called; the end of the cancellation
                    (e.outcome as? Outcome.Takeover)?.let { e = user.takeover(it, running) ?: return null }
                    return e
                }

                override suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented {
                    val e = exec
                    val a = stuckAdvice(verdicts, StuckAdvice.typedText(verb, args, e.content))
                    advice = a
                    val content = if (verdicts.isEmpty() && advice == null) e.content
                    else JsonObject(e.content +
                        (if (verdicts.isEmpty()) emptyMap() else mapOf("guard" to JsonArray(verdicts.map { it.toJson() }))) +
                        (advice?.let { mapOf("advice" to JsonPrimitive(it)) } ?: emptyMap()))
                    val isError = (e.content["ok"] as? JsonPrimitive)?.booleanOrNull == false
                    history += calls.results(Part.ToolResult(first.id, ScreenElementTable.text(content, flags.tablesAtBirth && !isError), isError, e.observations.map { it.tag }))
                    // Only if the port says "not a password box" explicitly
                    val secret = (e.content["secret"] as? JsonPrimitive)?.booleanOrNull != false
                    if (!waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secret))
                    return Presented(e, content)
                }

                override fun refused(content: JsonObject) {
                    history += calls.results(Part.ToolResult(first.id, content.toString(), isError = true))
                    recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                }

                // Not on the screen, the tool declares the step to ask (dial, reset and clear): use the same confirmation card as the payment to ask on the spot, the declaration is the step itself
                override suspend fun approve(request: ConfirmationRequest, taskWide: Boolean): ToolExecution =
                    user.confirm(Outcome.Confirm(request, request.app, taskWide, payment = false), step, running)
            })
            val ran = when (action) {
                is ActionOutcome.Cancelled -> return TaskState.Cancelled
                is ActionOutcome.Refused -> {
                    guards.stop?.let {
                        recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                        return StopRules.guard(it)
                    }
                    // Application permission denied to have been handed over to the model as a tool: not to finish the task, to change the route of the model or to explain to the user
                    if (AppAccessDenied.isAppAccessCode(action.code) || action.code == com.wangzan101.ultronpro.core.run.ManualControl.CHANGED) {
                        track.after(tools.verb(first.name), ok = false, guard = false, changed = null, recovery = false, app = null)
                        return null
                    }
                    // The model is only stopped by guards, stopped by confirmed level or not done on ULTRON-PRO; otherwise the enforcement entrance is not matched by the other refusals
                    check(action.hit != null || action.code == Refusals.OWN_APP) { "unexpected refusal ${action.code} for ${first.name}" }
                    // Blocked at confirmed level: without counting failed melting, hand over to the model walk-in confirmation process
                    track.after(tools.verb(first.name), ok = false, guard = action.before.isNotEmpty(), changed = null, recovery = false, app = null)
                    return null
                }
                is ActionOutcome.Ran -> action
            }
            val exec = ran.exec
            val noNewData = newData.after(verb, exec)
            if (noNewData) emit(RunEvent.State(now(), "no_new_data", NewDataTracker.LIMIT.toString()))
            if (verb == Verb.HandToUser && (args["reason"] as? JsonPrimitive)?.contentOrNull == PAYMENT) paymentHandedOver = true
            val isError = (exec.content["ok"] as? JsonPrimitive)?.booleanOrNull == false
            noteResultEvents(verb, exec.content)
            exec.place?.let { place = it }
            track.after(tools.verb(first.name), !isError, ran.verdicts.isNotEmpty() || advice != null, exec.changed, false, exec.place?.name)
            if (eachLoop.feed(verb, !isError)) {
                history += ctx.notice(EACH_LOOP_SOURCE, Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS))
                track.markRecovery()
            }
            val picture = ran.picture
            val shotId = ran.shotId
            if (picture != null && shotId != null) {
                record { sink.media(shotId, picture) }
                media.getOrPut(step) { mutableListOf() } += shotId
                emit(RunEvent.Media(now(), shotId, step, RunEvent.placeLabel(place)))
            }

            val questionEnd = verb == Verb.EndNotDone && exec.outcome is Outcome.Failure && changeWentThrough && !endQuestioned
            if (verb != Verb.EndNotDone) {
                if (isError) changeWentThrough = false
                else if (exec.committed) changeWentThrough = true
            }
            val stopNow = guards.stop ?: executor.offScreenStop
            val end = StopRules.afterAction(exec.outcome, stopNow)
            if (end != null) {
                if (stopNow == null && questionEnd) {
                    endQuestioned = true
                    emit(RunEvent.State(now(), "end_not_done_questioned", first.name))
                    history += ctx.notice(END_QUESTION_SOURCE, Feedback["loop.end_not_done_after_change"])
                    return null
                }
                // The user just added to the model when he couldn't do it himself: no end, and then go on with it; the guard said stop and end
                if (stopNow == null && exec.outcome is Outcome.Failure && inbox?.closeUnlessSteered() == false) {
                    appendSteers(history, inbox)
                    return null
                }
                return end
            }

            if (exec.images.isNotEmpty()) {
                // The image file read is not screen, not screenshotId
                history += Message(Role.User, listOf(Part.Text(NoticePolicy.imageNote(verb, offScreen))) +
                    exec.images.mapIndexed { i, img -> tools.modelImage(img, if (offScreen) null else exec.imageIds.getOrNull(i)) }, Author.UltronPro)
            }
            for (lookup in NoticePolicy.knowledgeAfter(verb, exec.place, !isError)) when (lookup) {
                is KnowledgeLookup.App -> injectKnowledge(history, knowledge?.byPackage(lookup.pkg), lookup.pkg)
                // The same knowledge doesn't repeat
                is KnowledgeLookup.Site -> if (visitedSites.add(lookup.host)) injectKnowledge(history, knowledge?.byDomain(lookup.host), null)
            }
            if (progress.plan.complete) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.Completed)
            if (noNewData) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.NoNewData)
            return null
        }
    }

    companion object {
        const val STEER_MARKER = "<user_interjection>"
        /** Changed to the source name of the reminder when end_not_done is called later (see handleTool). */
        const val END_QUESTION_SOURCE = "end_not_done"
        const val DEFAULT_MAX_STEPS = 60
        /** The name of the running event that takes (milliseconds) for each stage of the deployment, see [reportOpening]. */
        const val OPENING_STATE = "opening_ms"
        /** Start giving the model’s App candidates (package names, separated by commas), see [AppCandidates]. */
        const val APP_CANDIDATES_STATE = "app_candidates"
        /** Normal tasks do not have a fixed step cutoff; explicit step budgets are only used for evaluation and subtasks with specified caps. */
        const val UNLIMITED_STEPS = Int.MAX_VALUE
        /** Instructions for this step in the interface during verification. */
        const val VERIFYING_NOTE = "Verifying results"
        val APPROVED_STEP_FIRST: String get() = Feedback["approved_step_first"]
        /** There are several points in the answer that are still not correct after returning once. The ending description starts like this (click [TaskState.Succeeded.unconfirmed] on the interface to mark them one by one). */
        const val UNCONFIRMED_NOTE = "No:"
        /** hand_to_user The reason when handing it to the user for payment; payment is irreversible, please check the answer separately. */
        internal const val PAYMENT = "payment"
        /** The source tag of the repeated reminder of work item by item. */
        internal const val EACH_LOOP_SOURCE = "each loop"
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L
        /** Return the reminder in the tool results after takeover (click it to confirm the interface test). */
        val HANDBACK_NOTE: String get() = UserExchange.HANDBACK_NOTE

        /** The user ordered "I'm done." */
        val USER_FINISHED_NOTE: String get() = Feedback["user_finished_note"]
    }

    internal fun now() = clock()

    // Time at which the start of the round: one-time opening_ms (ms per session) before first asking the model, then empty
    internal var openingMarks = mutableListOf<Pair<String, Long>>()
    internal fun openingMark(name: String) { if (openingMarks.isNotEmpty()) openingMarks += name to now() }
    internal fun reportOpening() {
        if (openingMarks.size < 2) return
        openingMark("ask")
        val detail = openingMarks.zipWithNext { (_, a), (name, b) -> "$name=${b - a}" }.joinToString(",")
        openingMarks = mutableListOf()
        emit(RunEvent.State(now(), OPENING_STATE, detail))
    }

    internal fun detail(s: String) = RunEvent.clip(Redactor.text(s))

    internal inline fun record(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The record failure does not affect the mission
        }
    }

    internal fun emit(e: RunEvent) = record { sink.event(e) }

    internal fun ended(end: TaskState?): RunEvent.TaskEnded = when (end) {
        // Checked but not verified (included as unrecognized): write unverified, and evaluate, dialogue with the same statement
        is TaskState.Succeeded -> RunEvent.TaskEnded(now(), if (end.doubtful) "unverified" else "succeeded", Redactor.text(end.answer))
        is TaskState.Failed -> RunEvent.TaskEnded(now(), "failed", Redactor.text(end.reason), end.kind.name.lowercase())
        TaskState.Cancelled -> RunEvent.TaskEnded(now(), "cancelled", FailureTexts.text(FailureCode.Cancelled))
        else -> RunEvent.TaskEnded(now(), "error", FailureTexts.text(FailureCode.Aborted))
    }

    internal fun waitingEvent(s: TaskState): RunEvent.State = when (s) {
        is TaskState.Held -> RunEvent.State(now(), s.reason.code, detail(s.reason.why))
        else -> RunEvent.State(now(), s::class.simpleName.orEmpty(), "")
    }
}
