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

/** Another look after finishing: the content and the image are at the same moment. */
internal fun batchViewNote(content: String) = Feedback.format("batch_view_note", "screen" to content)

/** After removing the progress block, the rest of the text remains as an assistant message; Calls and their private data are preserved as-is. */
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
/** Check local memory and skill data, as well as records from previous rounds: these calls won't open the app or website, so it's not considered hands-on. */
private val DISCUSSION_LOOKUP_VERBS = setOf(Verb.MemorySearch, Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.HistoryRead, Verb.NoticesRead)

/**
 * Drive the loop of the "Model ↔ Tool" and only schedule it: ask the model ([ModelCaller]) → pass execution entry ([[ActionExecutor]) →
 * Decide reminders, suggestions, and endings according to strategy ([[TurnPolicy], [[[StopRules], [[StuckAdvice], [[NoticePolicy]) Write reminders, suggestions, and endings → into history.
 * Conclusion: Replies without tool calls are the final answer to the user (check [AnswerReview], source from code in the evidence ledger);
 * The text written on call is the progress note ([TaskState.Running.narration]). If you can't succeed, you have to ask the user, have the user do it themselves, and go their separate end_not_done.
 * ask_user、hand_to_user。 Only empty replies (or replies truncated by output limits) will be notified, and only once.
 * Each round only executes the first tool call, writes the operation before [gate] (which hangs if the prerequisite of the ability is not met, such as phone lock screen), and the guard conclusion is placed in the guard field of the tool result.
 * Before gate suspends, use setWaiting to report the reason (the capability gives [TaskState.Held]), and pass null when releasing;
 * This status is displayed externally during the waiting period, and Running resumes after finishing.
 * The execution process is handed over to [[RunEvent] to [sink] (already desensitized, large fields truncated), and the saved footage is handed over via [RunSink.media].
 */
class AgentLoop(
    internal val model: ChatModel,
    internal val tools: ToolDispatcher,
    internal val basePrompt: String,
    internal val maxSteps: Int = DEFAULT_MAX_STEPS,
    internal val gate: suspend (setWaiting: (TaskState?) -> Unit) -> Unit = {},
    internal val knowledge: KnowledgeStore? = null,
    /** Screen images (page structure) of each app; Do not inject when null. When entering an app with images, it is given along with the APP.md. */
    internal val screenMaps: ScreenMapStore? = null,
    sink: RunSink = RunSink.NONE,
    /** Apps installed (package name, display name), only used to select reference materials by task text; If not available, treat as an empty list. */
    internal val installedApps: suspend () -> List<Pair<String, String>> = { emptyList() },
    /** Ask the system to be responsible for a certain type of phone (calculator, calendar, ......) Which app is the one, and at the start, it is used as a candidate for the app (see [AppCandidates]); When null, search only by display name. */
    internal val appKinds: AppKindLookup? = null,
    /** Final responses to independent verification requested before handing over and based on risk (see [AnswerReview]); When null, only perform literal checks (product path must be provided). */
    internal val verifier: Verifier? = null,
    /** Payment confirmation checkpoints; Runs the path autonomously with null and does not provide request_confirmation to the model. */
    internal val confirmations: ConfirmationGate? = ConfirmationGate(),
    /** Inquiry / Autonomy (if switching to autonomy midway, start from the next step); Default query. */
    internal val approvals: ApprovalSettings = ApprovalSettings.ASK,
    /** Wait for the user to respond and confirm the time limit; at that time, disagree will be considered; Wait continuously when null (test). */
    confirmTimeoutMs: Long? = null,
    /** ULTRON-PRO's own package name: Do not perform write operations on it. */
    internal val selfPackage: String? = null,
    /** Follow-up questions (ask_user and ambiguity issues before work starts), etc. user response time limits; Timer uses the clock of the coroutine scheduler, and virtual time is used in testing. */
    inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    /** Facts for choosing a channel; It was given a line of "available channels" right at the beginning of the task. */
    internal val channelFacts: (suspend () -> ChannelFacts)? = null,
    /** Speed boost switch; Default is all off. */
    val flags: SpeedFlags = SpeedFlags.OFF,
    /** Event time and time-consuming clocks; In testing, switch to a fake clock. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** Division of labor between large and small models; Only used when flags.lightSteps is open. */
    router: ModelRouter? = null,
    /** Planning the model used in the task phase ([stages]) (lightweight model); null uses the master model. */
    internal val stagePlanner: ChatModel? = null,
    /** Route matching for experience replays; Only used when flags.replay is open. */
    routes: RouteMatcher? = null,
    /** Skill catalog (including individual skills); At the start of the task, list all skills and index several app/site knowledge items according to the target. Do not index when closed as null or [recommendSkills]. */
    internal val skills: GuideCatalog? = null,
    internal val recommendSkills: Boolean = true,
    /** Memory; Do not retrieve, inject, or provide memory_* tools when null (or the master switch is off). */
    internal val memory: MemoryStore? = null,
    /** The local time in the runtime state is written according to this time zone. */
    internal val zone: ZoneId = ZoneId.systemDefault(),
    /** Retries when model calls encounter temporary failures (rate limiting, 5xx, network). */
    retry: RetryPolicy = RetryPolicy(),
    /** Accept replies without a call and ask once before the final answer (see [BeforeAccept]); Accepted by default. After the steps are used up, the final round is not asked. */
    internal val beforeAccept: suspend (answer: String) -> BeforeAccept = { BeforeAccept.Accept },
    internal val interaction: Interaction = LocalInteraction,
    internal val profileSnapshot: List<ProfileEntry> = emptyList(),
    internal val autonomous: Boolean = false,
    /** The part where the initiative is saved from notifications and qualified to carry into this mission (see [com.wangzan101.ultronpro.core.proactive.ObservedContext]); Not null. */
    internal val observed: String? = null,
    /** Additional notes (background and summary) attached when handing out front desk activities; Enter the context using ULTRON-PRO's description, not the user's original words ([utterances]). Not null. */
    internal val deskNote: String? = null,
    /** In the front desk chat of the dispatch activity, users themselves have said: quotes used only for recognizing memories and skills ("remember that address just now"), without entering the context. */
    internal val deskWords: List<String> = emptyList(),
    /** The small application index at the start (see [com.wangzan101.ultronpro.core.miniapp.MiniAppIndex]) is selected by the caller according to the source; Not null. */
    internal val miniapps: String? = null,
    /** Interactive interface enables visible text flow; Reviews and background calls preserve the original request format. */
    internal val streamReplies: Boolean = false,
    /** The screen sent by the user in this conversation (see [UserScreenTurns]); When there is no screen, the line with the screen is given to the model as is. */
    internal val userScreens: UserScreenSource? = null,
    /** Reviews can retain the old final verification; Interactive products are observed during execution, and the final summary only summarizes the source. */
    internal val reviewFinalAnswer: Boolean = true,
    /** The interval between two consecutive external actions (sending, submitting) within the same website or app; Default is not equal. */
    internal val outwardPacing: OutwardPacing = OutwardPacing.Off,
    /** The backup chain of the main model. */
    internal val modelFallbacks: List<ChatModel> = emptyList(),
    internal val trace: RunTrace? = null,
    /** Plugin prompt hook: the assembled system prompt sends the model past it; Issue as is when null. */
    internal val promptTransform: (suspend (String) -> String)? = null,
    /** Personality used in this round (name · revision number); Only write to the runtime record, do not participate in prompt assembly. No personality is null. */
    internal val personaLabel: String? = null,
    internal val stages: TaskStages? = null,
) {
    init {
        require(maxSteps > 0) { "maxSteps must be positive" }
        // Only when playback is enabled will the target element and anchor point be retrieved before writing operations
        tools.captureTargets = flags.replay
        tools.observeMcpCalls(::showMcpCall)
    }

    /** Operation records: written in causal order (see [RecordOrder]). */
    val events = RunEventBus().also { bus ->
        bus.subscribe(sink)
        trace?.let { bus.subscribe(it) }
    }
    internal val sink = RecordOrder(events).also { order ->
        // Each observation entered into the evidence ledger as is recorded (following the result of the call that was read).
        tools.observer = { record { order.observed(RunEvent.Observed.of(it)) } }
    }

    internal val caller = ModelCaller(model, tools, router, flags, retry, ::emit, ::now, autonomous, trace, modelFallbacks)
    /** Context generator for this task (shell, budget, references provided). */
    internal var ctx = ContextBuilder()
    /** The screen sent by the user in this task (created at the start of the game). */
    internal var screens: UserScreenTurns? = null
    /** This time, the original words were given to the model (when wearing the screen, it was replaced with an explanation, see [UserScreenTurns]); Not yet started for null. Determine the ending, retrieve memories, and read it accordingly. */
    @Volatile var taskText: String? = null
        internal set
    /**
     * In the user's most recent sentence (opening remarks or interjections), the characters he typed this time are shown in [ownWords]; If you don't type in the interjection (only send the screen, select words), use the previous sentence.
     * Language prompts and answers for language checks press it; The quotes for memories and skills are [UserWords.said] (and even recognizes the quotes from his own words).
     */
    internal var latestWords = ""

    internal val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()

    @Volatile internal var usedMemory: List<String> = emptyList()
    /** The item number listed in the memory block for this task; Read after the task ends. */
    val usedMemoryIds: List<String> get() = usedMemory

    /** Did you bring the "Obtained from the Notice" segment when starting this mission? Read after the task ends (once you bring it, it won't automatically retrieve memories, so you don't need to read the run record to know it). */
    val carriedObserved: Boolean get() = observed != null

    /** Ability sets that were really used in this mission (counted as this round, the next round starts in advance); Read after the task ends. */
    val usedGroups: Set<String> get() = tools.used

    /** What the user said this time (for citation verification of memory_save and skill_save); Once given, collect them, only in memory, and start clearing each task. */
    internal val utterances get() = tools.utterances

    internal val user = UserExchange(tools, confirmations, confirmTimeoutMs, inputTimeoutMs, { utterances }, { _state.value = it }, ::emit, ::now)
    /** Immediate consent for the own tool: reuse the path the user answers, and wait for the same tool call, without splitting into two steps. */
    internal val askPort = object : AskPort {
        override suspend fun awaitAnswer(prompt: String, options: List<String>?) = user.awaitAnswer(prompt, options)
    }
    init { tools.ctx.ask = askPort }
    internal val replay = routes?.let { RouteReplay(it, tools, ::awaitGate, { r -> gateState = r; _state.value = r }, ::emit, clock) }

    @Volatile internal var job: Job? = null
    /** The interface state that reverts after locking the screen or waiting for a stolen level (current step, batch or replay). */
    @Volatile internal var gateState: TaskState = TaskState.Idle
    @Volatile internal var cancelRequested = false
    /** The step where the request is withdrawn by interruption; Later delayed streaming text will no longer be displayed. */
    @Volatile internal var interruptedStep = 0
    /** Immediately following the earlier call, the casually written text (see [AnswerCarry]); Subsequent calls are cleared without writing the main text. */
    @Volatile internal var carriedBody: String? = null
    /** In the previous rounds of this conversation, users only understood and followed up with questions from the checker; Nothing about the model of work. */
    internal var earlierGoals: List<String> = emptyList()
    /** The outcome of this operation; After judging the ending, route counting must be done using ([noteOutcome]). */
    @Volatile internal var lastEnd: TaskState? = null
    /** This run was hands-on: using tools other than Lookup (Memory, Knowledge, Skills, History, Notifications), or replaying according to the route. Pure Q&A is false, and the ending is decided based on whether to judge the ending. */
    @Volatile var handsOn: Boolean = false
        private set
    internal val review = AnswerReview(tools, verifier, ::emit, ::now)
    /** Each step of this task is numbered (step → number), and the source of the answer is attached to the image. */
    internal val media = mutableMapOf<Int, MutableList<Int>>()
    /** The answer to this task has been returned once due to a verification error; If the match is not met, it will be marked as unconfirmed and not returned. */
    internal var gapsNudged = false
    internal var provenance = RunProvenance()
    /** Can this run be done according to the route learned first (see [RunSpec.replay]?). */
    internal var replayAllowed = true
    val activeAsk: Delivery.Ask? get() = user.activeAsk

    /** New entry: Interjection and control within the same dialogue are accessed via [inbox]; The old entry continues to use the same execution path. */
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
        // Consent is valid only for one task
        confirmations?.reset()
        utterances?.clear()
        emit(RunEvent.TaskStarted(now(), Redactor.text(task), model.name,
            origin = runProvenance.origin.takeIf { it != RunOrigin.Ui }?.name?.lowercase(),
            stepLimit = maxSteps.takeIf { it != Int.MAX_VALUE }))
        // Personalities are recorded after TaskStarted, and the timeline is read by 'Who was used at the start'; No personality is left unwritten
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
                // The interjection signal is placed within the context of the entire run: withdrawing the waiting that doesn't cause loss is thus prematurely ended (see waitOrSteer).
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

    /** Before write operation [gate]: Display the reason for waiting externally during the suspension period, and resume [gateState] after it ends. */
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
     * After the submitted answer is judged as the ending ([OutcomeJudge]), call: The route completed in the playback is only recorded as successful once when ([LearnGate]) is completed.
     * Failed or canceled tasks are neither assigned nor called; If not called, no success is recorded.
     */
    suspend fun noteOutcome(outcome: RunOutcome) {
        val end = lastEnd ?: return
        replay?.noteResult(end, outcome)
    }

    /** The outcome of handover and takeover; The ending is handed over to the model as the tool result of the hand_to_user. */
    suspend fun resumeAfterTakeover(result: HandBack) = user.resumeAfterTakeover(result)

    /** Old return method: always counted as complete; [note] means the user has completed the process themselves. */
    suspend fun resumeAfterTakeover(note: String) =
        resumeAfterTakeover(HandBack(HandBackOutcome.complete, userFinished = note == USER_FINISHED_NOTE))

    /** Answering follow-up questions; If there is no waiting question (timed out, answered), return false, indicating the user is late to answer. */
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

    /** Currently, the toollist and system prompt for the model are: change it when expanding a new group; if not expanded, it remains unchanged. */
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
            // Prompt versions are counted as each group is expanded: the same prompt does not differ depending on which groups are expanded this time
            val everything = tools.offeredNow(extra, all = true).filter(::keep)
            emit(RunEvent.PromptVersion(now(), PromptVersion.of(SystemPrompt.assemble(basePrompt, tools.promptSections(everything, all = true)), everything)))
            return everything.map { it.name }
        }

        // Before asking the model every time: when expanding a new group, the tool and system prompts change accordingly; Without unfolding, it remains unchanged word for word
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
        // Opening preload: groups used in the previous round, and definitely useful this time (see ToolDispatcher.preload)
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
        // All context except the user's original speech is generated by it: unified shell, unified budget
        ctx = ContextBuilder(ContextBudget.forWindow(model.capabilities.contextTokens), zone = zone)
        val (history, labels) = prepareHistory(opening)
        return LoopSession(opening, offer, allToolNames, guards, recorder, executor, history, labels, inbox).run()
    }

    /** The state of model rotation and tool execution shared within a run; Each pending phase manages its own temporary quantities. */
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
        // Only after adjusting tools can you obtain materials that can be verified; Handing over payment to users is the same as releasing the user to the public; the answer is to verify separately
        private var acted = false
        private var paymentHandedOver = false
        // The user has answered the follow-up question but has not done anything else: At this point, you need to submit an answer and remind you to follow it up (see [owedFollowUp])
        private var answered: String? = null
        private var followUpNudged = false
        private var resultReadNudged = false
        private var languageNudged = false
        // Tool calls that omit text replies have just been returned once (see [LeakedToolCall]); Once the tool is adjusted normally, it will be recalculated
        private var leakNudged = false
        // The last time the result explained the change was made into a call (the tool declares committed on the result, see [ToolExecution.committed]: save the app, write a note or undo a batch, write memory, change the scheduled task, and ULTRON-PRO's own settings), and since then, the call has not failed.
        // At this point, end_not_done is mostly used as a "finishing touch": "The task is complete, no need to end failure." But the task was recorded but not completed. Remind me once, then adjust before it counts
        private var changeWentThrough = false
        private var endQuestioned = false
        private fun facts() = ReviewFacts(acted, paymentHandedOver || recorder.outwardActs > 0, recorder.lastChangeMark?.let { !tools.readSince(it) } == true)
        // Each site on the webpage only searches for knowledge once by domain name upon first entry
        private val visitedSites = mutableSetOf<String>()

        // Where the task is at the moment (App, Site ......); Given by the capability side based on the result of each call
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
            // Before the first model call: if a suitable route is found, follow it first; do not adjust the model; Return the model either after finishing or not matching up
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
            // Start time is recorded before the user returns control: manual takeover time does not count toward the start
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
            // The word written on call is the progress description; use it for the real-time line on the interface first
            val narration = text.takeIf { !calls.isEmpty && it.isNotEmpty() }
            _state.value = TaskState.Running(step, note, tool, progress = progress.state(step), reason = reason, narration = narration,
                preview = text.takeIf { streamReplies && calls.isEmpty && it.isNotEmpty() })
            // Reply with a call will be remembered after execution: check whether the port reports the password box
            fun recordReply(argsJson: String?) = emit(RunEvent.ModelReply(
                now(), step, RunEvent.clip(Redactor.text(text)), tool, argsJson,
                reply.usage?.inputTokens, reply.usage?.outputTokens, reply.usage?.cachedInputTokens, latencyMs,
                if (caller.recordRoles) used.name else null, if (caller.recordRoles) caller.roleOf(used) else null, retryWaitMs = retryWaitMs,
                group = caller.groupOf(used),
                repliedAtMs = repliedAtMs,
            ))

            val first = calls.action
            // Replies truncated by output limits may contain only half of the parameters: not executed, returning truncation errors to redo the model; It ended after three consecutive attempts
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

        /** Non-callable replies include: progress notes, final responses, and various checks before submission. */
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
            // When the model gives a final answer, it first accepts the interjection from users in transit before deciding whether to submit the answer.
            if (keepFinished(history, inbox)) return null
            // Empty replies, half-sentences cut off by output caps, are not answers: remind once, and then it's over
            if (text.isEmpty() || stopReason == StopReason.MaxTokens) {
                val n = TurnPolicy.afterEmpty(emptyNudged, truncated = text.isNotEmpty()) ?: return StopRules.noAnswer()
                emptyNudged = true
                history += ctx.notice(n.source, n.text)
                return null
            }
            emptyNudged = false
            // The tool call was omitted as text (the server did not parse it as a call): not an answer. Return once and recall via the tool interface;
            // Then they missed it again and ended without handing over the original marker to the user
            val leaked = LeakedToolCall.find(text, allToolNames)
            if (leaked != null) {
                if (leakNudged) return StopRules.toolCallAsText()
                leakNudged = true
                emit(RunEvent.State(now(), "tool_call_as_text", RunEvent.clip(leaked)))
                TurnPolicy.leakedToolCall(leaked).let { history += ctx.notice(it.source, it.text) }
                return null
            }
            // The user has just agreed or answered something, but then does nothing: remind them to follow it first or explain why they didn't; Then check as usual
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
            // The main text of the response was not the user's most recent sentence: revert and rewrite the entire paragraph; After rewriting, he still didn't hand over the duplicate
            if (!languageNudged) {
                val mismatch = ReplyLanguage.mismatch(latestWords, text)
                if (mismatch != null) {
                    languageNudged = true
                    TurnPolicy.language(mismatch).let { history += ctx.notice(it.source, it.text) }
                    return null
                }
            }
            // Replies without a call are the final answers; Product paths only organize sources.
            val result = conclude(task, text, step, currentFacts, history)
            if (result != null) {
                // Before handing it over, there was a comment (when checking and organizing sources): No wrap-up, just keep it with you; If not, close the inbox; the next step is for the next matter
                if (inbox?.closeUnlessSteered() == false) { keepFinished(history, inbox); return null }
                return result
            }
            return null
        }

        /** Responses with calls: batch steps, level confirmation, single-step execution, and post-execution final judgments. */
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
            // After answering, he did something else: that answer had a continuation
            answered = null

            if (stages != null && tools.verb(first.name) !in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser)) {
                stages.planIfNeeded(latestWords, stagePlanner ?: model)
            }
            trace?.toolStarted(step, first.name, first.id, now())
            val args = parseArgs(first.argsJson)

            // The step the user just agreed to must be done separately: steps in the batch without consent will be blocked by the level if you sneak in, and consent may be used or voided by other steps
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
                        // Just like the single-step step, it counts as a stuck reminder for repeated input of the same word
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
                    // Wait for the user's (follow-up question, takeover): Before waiting, note the reply, cancel the task while waiting, and it can be saved in the runtime
                    waitsForUser = e.outcome is Outcome.Input || e.outcome is Outcome.Takeover
                    if (waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                    // The answer to the follow-up question (or timeout) is the result of the tool called this time, and the call is paired with the result
                    (e.outcome as? Outcome.Input)?.let { o ->
                        e = user.input(o, running)
                        if (e.content["ok"] == JsonPrimitive(true)) answered = o.prompt
                    }
                    // When the tool is returned, the result is the result of the tool called this time; The cancellation task is thus complete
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
                    // Only when the port explicitly states "not a password box" is the original text recorded
                    val secret = (e.content["secret"] as? JsonPrimitive)?.booleanOrNull != false
                    if (!waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secret))
                    return Presented(e, content)
                }

                override fun refused(content: JsonObject) {
                    history += calls.results(Part.ToolResult(first.id, content.toString(), isError = true))
                    recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                }

                // Not on the screen, the tool states the steps to ask (dialing, reset, clearing): Ask on the spot using the same confirmation card as the payment; declaration itself is this step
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
                    // Application permission denial has been handed over to the model as a tool result from the execution entry point: do not end the task, let the model change route, or explain to the user
                    if (AppAccessDenied.isAppAccessCode(action.code) || action.code == com.wangzan101.ultronpro.core.run.ManualControl.CHANGED) {
                        track.after(tools.verb(first.name), ok = false, guard = false, changed = null, recovery = false, app = null)
                        return null
                    }
                    // Stepping a model will only be stopped by guards, stopped by confirmed levels, or refused to perform if it affects ULTRON-PRO itself; Other refusals indicate that the execution entry does not align here
                    check(action.hit != null || action.code == Refusals.OWN_APP) { "unexpected refusal ${action.code} for ${first.name}" }
                    // Blocked by a confirmed stage: Failure is not counted as a circuit breaker, and the model is handed over to the confirmation process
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
                // When the model says it can't be done (end_not_done), the user just adds a message: No wrap-up, keep doing it with that sentence; The guard stopped and the event ended as usual
                if (stopNow == null && exec.outcome is Outcome.Failure && inbox?.closeUnlessSteered() == false) {
                    appendSteers(history, inbox)
                    return null
                }
                return end
            }

            if (exec.images.isNotEmpty()) {
                // The image file you read is not a screen image and does not include a screenshotId
                history += Message(Role.User, listOf(Part.Text(NoticePolicy.imageNote(verb, offScreen))) +
                    exec.images.mapIndexed { i, img -> tools.modelImage(img, if (offScreen) null else exec.imageIds.getOrNull(i)) }, Author.UltronPro)
            }
            for (lookup in NoticePolicy.knowledgeAfter(verb, exec.place, !isError)) when (lookup) {
                is KnowledgeLookup.App -> injectKnowledge(history, knowledge?.byPackage(lookup.pkg), lookup.pkg)
                // The same knowledge is not reinjected
                is KnowledgeLookup.Site -> if (visitedSites.add(lookup.host)) injectKnowledge(history, knowledge?.byDomain(lookup.host), null)
            }
            if (progress.plan.complete) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.Completed)
            if (noNewData) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.NoNewData)
            return null
        }
    }

    companion object {
        const val STEER_MARKER = "<user_interjection>"
        /** Changed to the source name of the reminder when calling end_not_done again (see handleTool). */
        const val END_QUESTION_SOURCE = "end_not_done"
        const val DEFAULT_MAX_STEPS = 60
        /** The name of the running event that took time (in milliseconds) for each segment at the start is shown in [reportOpening]. */
        const val OPENING_STATE = "opening_ms"
        /** At the start, the model is given App candidates (package names, comma-separated), see [AppCandidates]. */
        const val APP_CANDIDATES_STATE = "app_candidates"
        /** Normal tasks do not have fixed step cutoffs; Explicit step budgets are only used for subtasks that evaluate and specify limits. */
        const val UNLIMITED_STEPS = Int.MAX_VALUE
        /** Description of this step on the verification interface. */
        const val VERIFYING_NOTE = "Verification of results"
        val APPROVED_STEP_FIRST: String get() = Feedback["approved_step_first"]
        /** In the answer, after being rejected once, there are still a few points that still didn't match; the ending notes start as this (the interface marks each item separately by [[[0]]). */
        const val UNCONFIRMED_NOTE = "Unconfirmed:"
        /** hand_to_user The reason for handing over payment to the user; Payment is irreversible; please verify the answer separately. */
        internal const val PAYMENT = "payment"
        /** Repeat the source tag for each action reminding you of each task. */
        internal const val EACH_LOOP_SOURCE = "each loop"
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L
        /** Return the reminder in the tool results after handover (interface testing as it is). */
        val HANDBACK_NOTE: String get() = UserExchange.HANDBACK_NOTE

        /** The user clicked, "I finished it myself." */
        val USER_FINISHED_NOTE: String get() = Feedback["user_finished_note"]
    }

    internal fun now() = clock()

    // The start of each segment: before the first question, record opening_ms (milliseconds per segment), then clear the data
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
            // Recording failures do not affect the task
        }
    }

    internal fun emit(e: RunEvent) = record { sink.event(e) }

    internal fun ended(end: TaskState?): RunEvent.TaskEnded = when (end) {
        // Verified but not verified (including those marked as unconfirmed): recorded as unverified, same as reviews and conversation records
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
