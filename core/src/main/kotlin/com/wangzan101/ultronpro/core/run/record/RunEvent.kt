package com.wangzan101.ultronpro.core.run.record

import com.wangzan101.ultronpro.core.learn.replay.Anchors
import com.wangzan101.ultronpro.core.learn.replay.Selector
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.model.usage.TaskCost
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.wangzan101.ultronpro.core.screen.observation.InputHints
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.Trust

/** An event in the running record; the file is a line of events.jsonl, and the `type` field distinguishes the type. */
@Serializable
sealed interface RunEvent {
    val atMs: Long

    /** The frames before and after a screen action has been performed. Leave null for missing pictures and do not use nearby screenshots to pretend to be; it has nothing to do with route re-execution. */
    @Serializable @SerialName("task_playback")
    data class TaskPlayback(
        override val atMs: Long, val step: Int, val tool: String, val callId: String,
        val beforeId: Int?, val afterId: Int?, val mark: PlaybackMark? = null,
        val succeeded: Boolean = true, val source: String = "model",
    ) : RunEvent

    /**
     * [origin] Who initiated this run (the lowercase name of `RunOrigin`); do not write if it was initiated on the mobile phone. [stepLimit] is null if there is no limit.
     * [tokenBudget] is only reserved for reading old records (earlier task-level Token budget), and is no longer written.
     */
    @Serializable @SerialName("task_started")
    data class TaskStarted(
        override val atMs: Long, val goal: String, val model: String,
        val origin: String? = null, val stepLimit: Int? = null, val tokenBudget: Long? = null,
    ) : RunEvent

    /** A summary of the system prompt words and tool definitions sent to the model by this task ([com.wangzan101.ultronpro.core.prompt.PromptVersion]). */
    @Serializable @SerialName("prompt_version")
    data class PromptVersion(override val atMs: Long, val hash: String) : RunEvent

    /** Quantity or boundary progress; [total] is null when the total is unknown, and [boundary] is the latest confirmed location, date or entry. */
    @Serializable
    data class Progress(val name: String, val done: Int? = null, val total: Int? = null, val boundary: String? = null)

    /**
     * [fallback] indicates that no standard was listed, and [criteria] is only used in the original user. Progress updates in implementation are also used:
     * [progress] is the recently confirmed quantity/boundary, [complete] means that all criteria have been met or the quantity has been reached, and the main loop ends accordingly.
     */
    @Serializable @SerialName("criteria")
    data class Criteria(
        override val atMs: Long,
        val criteria: List<String>,
        val ambiguities: List<String>,
        val kind: String = "",
        val fallback: Boolean = false,
        val progress: Progress? = null,
        val complete: Boolean = false,
        val confirmedIds: Set<Int>? = null,
    ) : RunEvent

    /** [tool]/[argsJson] is the call actually executed in this round; the parameters have been desensitized. */
    @Serializable @SerialName("model_reply")
    data class ModelReply(
        override val atMs: Long,
        val step: Int,
        val text: String,
        val tool: String?,
        val argsJson: String?,
        val inputTokens: Int?,
        val outputTokens: Int?,
        val cachedTokens: Int?,
        /** The last request to be sent and the reply received; previous failed requests and backoffs are recorded in [retryWaitMs]. */
        val latencyMs: Long = 0,
        /** The actual model used in this call; null = main model. */
        val model: String? = null,
        /** When the division of labor between large and small models takes effect: main / light / light_rejected (the reply of the lightweight model was not executed, and the main model was asked instead); otherwise null. */
        val role: String? = null,
        /** Which model group the actual answering member belongs to; single model is null. */
        val group: String? = null,
        /** The time spent before retrying: the failed requests plus backoff waiting. */
        val retryWaitMs: Long = 0,
        /**
         * The time when the reply is received: the instructions for this step on the interface, what to do or the answer are displayed from this time (the reply with the call is not recorded until it is executed, [atMs] is later than it).
         * There are no replies and old records for the reassigned lightweight models.
         */
        val repliedAtMs: Long? = null,
    ) : RunEvent {
        /** This reply really drives this step (the reply of the reassigned lightweight model does not count). */
        val acted: Boolean get() = role != "light_rejected"
    }

    /** [resultJson] contains the guarded conclusion, write it down in its entirety; only words exceeding [MAX_RESULT] will be truncated and marked. */
    @Serializable @SerialName("tool_result")
    data class ToolResult(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val resultJson: String,
        val changed: Boolean?,
        val screenshotId: Int?,
        /** It takes time to execute the tool, including the stable interface in the port; it does not include waiting for users (confirmation, questioning, takeover). */
        val durationMs: Long = 0,
        /** Among them, the part where the interface is stable (it is valuable only when the port can report), and the time when the rhythm is intentionally stopped (the pause is made when changing pages after not reading enough of the page). */
        val waitMs: Long = 0,
        /** model | batch | replay | script (action in web_script) */
        val source: String = "model",
        /** The id of this call to the model; the route pairs the action with its result. */
        val callId: String? = null,
        /** Take a look at the time consuming of this step (only after the execution entry call; all 0s are ignored). */
        val timing: StepTiming? = null,
    ) : RunEvent

    /** The playback route reaches the [step]/[total] step; [matched] is false, which means it is returned to the model here. */
    @Serializable @SerialName("replay")
    data class Replay(override val atMs: Long, val routeId: String, val step: Int, val total: Int, val matched: Boolean, val detail: String) : RunEvent

    /** When a batch of actions reaches [step]/[total]; [stopped], [reason] explains why it stops here. */
    @Serializable @SerialName("batch")
    data class Batch(override val atMs: Long, val step: Int, val total: Int, val stopped: Boolean, val reason: String?) : RunEvent

    /**
     * The target element and the front and rear anchor points at the time of a write operation (the element list is incomplete after the tool result is truncated, and the route depends on it); [argsJson] has been desensitized.
     * [effective]: ok and the interface has changed, or the input readback is consistent, or the startup is successful. [callId] is the same as [ToolResult.callId] for the same call;
     * [protected]: The screen before the action is protected by the system against screenshots.
     */
    @Serializable @SerialName("action_target")
    data class ActionTarget(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val argsJson: String,
        val target: Selector?,
        val before: Anchors,
        val after: Anchors,
        val effective: Boolean,
        val callId: String? = null,
        val protected: Boolean = false,
        /** model | batch */
        val source: String = "model",
        /** The goal and anchor point of this step (sub-step in the batch) cannot be obtained; the route cannot be missing steps, and the entire route is not recorded. */
        val incomplete: Boolean = false,
    ) : RunEvent

    /**
     * The video is a screenshot (visualized: look back, screenshot from the source): [mediaId], [place], step [step], was then (package or "web domain").
     * The old record is screen_saved (change to this one when reading).
     */
    @Serializable @SerialName("media")
    data class Media(override val atMs: Long, val mediaId: Int, val step: Int, val place: String?) : RunEvent

    /**
     * An observation recorded in the evidence ledger (see [com.wangzan101.ultronpro.core.screen.observation.Observation]): The original text has been desensitized and truncated, and is the same as the one in the runtime ledger.
     * The review reconstructs the ledger accordingly. [id] is the number in the ledger (the source of the answer is pointed back to it); [kind] is the type of observation, and [source] is the ability to give it.
     * [inputs], [focused] are the words in the input box at that time (used to identify the input box echo; null when reading page content).
     * The old record is screen_text (only the read interface and the whole page text are recorded, and it is changed to this one when reading, [id] is 0).
     */
    @Serializable @SerialName("observed")
    data class Observed(
        override val atMs: Long, val step: Int, val text: String, val id: Int = 0, val kind: String = ObsKind.Read.wire,
        val source: String? = null, val place: Place? = null, val title: String? = null,
        val inputs: List<String>? = null, val focused: String? = null, val untrusted: Boolean = false,
    ) : RunEvent {
        /** Replace an observation. */
        fun observation() = Observation(ObsKind.ofWire(kind) ?: ObsKind.Read, text, source, place, title,
            trust = if (untrusted) Trust.Untrusted else Trust.Trusted, inputs = inputs?.let { InputHints(it, focused) }, step = step, atMs = atMs, id = id)

        companion object {
            /** An observation recorded in the ledger. */
            fun of(o: Observation) = Observed(o.atMs, o.step, o.text, o.id, o.kind.wire, o.source, o.place, o.title,
                o.inputs?.names, o.inputs?.focused, o.trust == Trust.Untrusted)
        }
    }

    /** The progress of an actual tool call. The reading classes can be displayed together, and the action classes can be displayed one by one; [obsIds] points to the original text read in this step, and [title] is the title of the page read. */
    @Serializable @SerialName("activity")
    data class Activity(
        override val atMs: Long,
        val step: Int,
        val kind: String,
        val label: String,
        val target: String? = null,
        val effect: String? = null,
        val obsIds: List<Int> = emptyList(),
        val source: String = "model",
        val callId: String? = null,
        val title: String? = null,
        /** This call was unsuccessful ([effect] is an error code, only for development). */
        val failed: Boolean = false,
        /** Irreversible judgment recognizes that this is an external action (send, submit); after stopping, when explaining what was done, count the number of times it was sent. */
        val outward: Boolean = false,
        /** The external MCP connector (name in the configuration) passed by this call; if the MCP is not passed, it is null. */
        val mcpConnector: String? = null,
    ) : RunEvent

    @Serializable @SerialName("state")
    data class State(override val atMs: Long, val name: String, val detail: String) : RunEvent {
        /** The interface follows the status of the work according to the name (interruption coordination); the other names only enter the record and timeline. */
        companion object {
            /** Interrupt and remove the reply being spoken; [detail] is the part that has been spoken. */
            const val REPLY_INTERRUPTED = "reply_interrupted"
            /** The reply has already been finished when I interrupt; [detail] is the reply. */
            const val REPLY_FINISHED_BEFORE_STEER = "reply_finished_before_steer"
            /** The interrupt has been handed over to the model; [detail] is the message number of the interrupt. */
            const val STEER_RECEIVED = "steer_received"
        }
    }

    @Serializable @SerialName("confirmation")
    data class Confirmation(
        override val atMs: Long,
        val action: String,
        val target: String?,
        val content: String?,
        val amount: String?,
        val decision: String?,
    ) : RunEvent

    /**
     * The approval conclusion of an action that is external, irreversible or requires money (determined by the code, not the model readme). [source] Who initiated it (model / batch / script / replay);
     * When [payment] is true, this step costs money (only it requires user consent when asked); [decision] allowed / required / mismatch / denied.
     */
    @Serializable @SerialName("approval")
    data class Approval(
        override val atMs: Long, val step: Int, val source: String, val tool: String, val action: String, val matched: String,
        val risk: String, val payment: Boolean = false, val decision: String,
    ) : RunEvent

    @Serializable @SerialName("takeover")
    data class Takeover(override val atMs: Long, val reason: String, val outcome: String?, val durationMs: Long?, val inputCount: Int?) : RunEvent

    @Serializable @SerialName("barrier")
    data class Barrier(override val atMs: Long, val kind: String) : RunEvent

    /**
     * Literal verification of the final answer (answer in step [step]): [claims] is the number of facts that can be verified in the answer, [unmatched] is the number of facts that cannot be found in the material read;
     * [outward] means that this task has done something external or irreversible (so another verification model is requested).
     */
    @Serializable @SerialName("answer_check")
    data class AnswerCheck(override val atMs: Long, val step: Int, val claims: Int, val unmatched: List<String>, val outward: Boolean = false) : RunEvent

    /** In the submitted answers, there are several parts that are still not correct after being returned once and are marked as unconfirmed. */
    @Serializable @SerialName("unconfirmed")
    data class Unconfirmed(override val atMs: Long, val step: Int, val items: List<String>) : RunEvent

    /** The code found the source of the answer in the evidence book (App or web page, step, cut-off of that step); the source on the interface used it. */
    @Serializable @SerialName("sources")
    data class Sources(override val atMs: Long, val items: List<com.wangzan101.ultronpro.core.safety.verify.AnswerSource>) : RunEvent

    /** [step]: The final answer of which step is being checked (in the old record, it is the finish call; this event may be recorded before or after the reply); the old record does not. */
    @Serializable @SerialName("verifier")
    data class Verifier(override val atMs: Long, val verdict: String, val detailJson: String, val step: Int? = null) : RunEvent

    /** The actual items listed in the memory block of this task (code records, not model readme). */
    @Serializable @SerialName("memory_used")
    data class MemoryUsed(override val atMs: Long, val ids: List<String>) : RunEvent

    /** Agent uses memory_save to save an entry; [status] is active / pending. */
    @Serializable @SerialName("memory_saved")
    data class MemorySaved(override val atMs: Long, val id: String, val kind: String, val status: String) : RunEvent

    /** Personal skills used: [how] = viewed (Agent viewed it with skill_read); there is also injected in the old record (the full text was injected from the previous task), which is still used when reading. */
    @Serializable @SerialName("skill_used")
    data class SkillUsed(override val atMs: Long, val name: String, val how: String) : RunEvent

    @Serializable @SerialName("compressed")
    data class Compressed(override val atMs: Long, val foldedSteps: Int) : RunEvent

    /** [outcome]:succeeded / unverified / failed / canceled / error; [kind] is the category of failure (the lowercase name of FailKind), the rest are null, and there are no old records. */
    @Serializable @SerialName("task_ended")
    data class TaskEnded(override val atMs: Long, val outcome: String, val answerOrReason: String, val kind: String? = null) : RunEvent

    /**
     * Total metered model calls during this run (see [com.wangzan101.ultronpro.core.model.usage.RunUsageTally]).
     * [calls] is the number of outer logic calls, including bypass calls such as intent judgment, verification, image viewing, compression, and outer layer failure retries;
     * [httpCalls] is the number of inference requests actually delivered to the HTTP client, including compatible retransmissions within the adapter. The old record does not have this item and cannot be reversed by [calls].
     * [unreported] / [httpUnreported] are respectively the number of logical calls with no reported usage, the number of actual requests that do not correspond to the final usage, and the token of failed requests that are not estimated.
     * Make a note at the end, after [TaskEnded]; the ending judgment and memory retrieval after handing in the answer are not included (the Token usage page is counted).
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Serializable @SerialName("model_calls")
    data class ModelCalls(
        override val atMs: Long, val calls: Int, val unreported: Int, val inputTokens: Long, val outputTokens: Long, val cachedTokens: Long,
        val httpCalls: Int? = null, val httpUnreported: Int? = null,
        /** Cost estimate (see [com.wangzan101.ultronpro.core.model.usage.RunCost]); the old record is called deepSeekCost and is still read out. */
        @kotlinx.serialization.json.JsonNames("deepSeekCost") val cost: TaskCost? = null,
    ) : RunEvent

    /**
     * After the answer is given to the user, the model is also asked to judge the outcome of this run according to the result the user wants (see [com.wangzan101.ultronpro.core.agent.OutcomeJudge]):
     * [outcome] is done / partial / not_possible / unknown (not judged as successful); [reason] means something is missing in one sentence. Records after [TaskEnded]; old records do not.
     */
    @Serializable @SerialName("outcome")
    data class OutcomeJudged(override val atMs: Long, val outcome: String, val reason: String = "", val model: String? = null) : RunEvent

    companion object {
        const val MAX_FIELD = 2000

        /** The upper limit of tool results: much larger than a one-screen element list, just to prevent abnormally large output from overwhelming the record file and memory. */
        const val MAX_RESULT = 100_000

        val json = Json { classDiscriminator = "type"; ignoreUnknownKeys = true }

        fun encode(e: RunEvent): String = json.encodeToString(serializer(), e)

        /** One line record; the events (screen_text, screen_saved) before the name change should be changed to the current writing method before reading. */
        fun decode(line: String): RunEvent = json.decodeFromJsonElement(serializer(), LegacyEvents.upgrade(json.parseToJsonElement(line)))

        /** The location in the running log is: App is a package name, the site is a "web domain name" (same way as previous records). */
        fun placeLabel(p: Place?): String? = p?.let { if (it.kind == com.wangzan101.ultronpro.core.screen.observation.PlaceKind.Site) "Website ${it.name}" else it.name }

        fun clip(s: String): String = if (s.length <= MAX_FIELD) s else s.takeWhole(MAX_FIELD) + "... (shortened)"

        fun clipResult(s: String): String =
            if (s.length <= MAX_RESULT) s else s.takeWhole(MAX_RESULT) + "... (shortened, original ${s.length})"
    }
}

/** Contents of run.json: summary of a run, accumulated from events. */
@Serializable
data class RunSummary(
    val id: String,
    val goal: String,
    val model: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val outcome: String? = null,
    val answerOrReason: String? = null,
    val criteria: List<String> = emptyList(),
    val verdict: String? = null,
    /** The outcome of the judgment after handing in the answer ([RunEvent.OutcomeJudged.outcome]); if not judged (failure, cancellation, old record), it is null. */
    val judged: String? = null,
    val steps: Int = 0,
    /** The upper limit of steps for this run (see [RunEvent.TaskStarted.stepLimit]); old records or no limit are null. */
    val stepLimit: Int? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedTokens: Int = 0,
    /** Who initiated it (see [RunEvent.TaskStarted.origin]); the one initiated on the mobile phone is empty. */
    val origin: String? = null,
) {
    /** Count an event into the summary. */
    fun with(e: RunEvent): RunSummary = when (e) {
        is RunEvent.TaskStarted -> copy(model = e.model, origin = e.origin, stepLimit = e.stepLimit)
        is RunEvent.Criteria -> copy(criteria = e.criteria)
        is RunEvent.ModelReply -> copy(
            steps = maxOf(steps, e.step),
            inputTokens = inputTokens + (e.inputTokens ?: 0),
            outputTokens = outputTokens + (e.outputTokens ?: 0),
            cachedTokens = cachedTokens + (e.cachedTokens ?: 0),
        )
        is RunEvent.Verifier -> copy(verdict = e.verdict)
        is RunEvent.TaskEnded -> copy(endedAtMs = e.atMs, outcome = e.outcome, answerOrReason = e.answerOrReason)
        is RunEvent.OutcomeJudged -> copy(judged = e.outcome)
        else -> this
    }
}

/**
 * Each segment in the time it takes to call a tool: [settleMs] wait for the interface to stabilize and wait for the interface to change; [typeMs] type one segment at a time; [paceMs] intentionally stop the rhythm
 * (The pause before the action in the App, the interval between external actions, and the pause on the web page are the same as [RunEvent.ToolResult.waitMs]); [readMs] reads the control tree;
 * [shotMs] Take a screenshot to the model; [ocrMs] Recognize the text on the screen; [gestureMs] The action itself (inject gestures and buttons). They are all included in durationMs and do not overlap with each other.
 * (Reading the screen in the waiting interface only counts as the waiting interface); the rest is to find the controls, check, and spell out the results. Each sub-step is recorded separately, and the outer layer does not contain sub-steps.
 */
@Serializable
data class StepTiming(
    val settleMs: Long = 0,
    val typeMs: Long = 0,
    val paceMs: Long = 0,
    val readMs: Long = 0,
    val shotMs: Long = 0,
    val ocrMs: Long = 0,
    val gestureMs: Long = 0,
) {
    val any: Boolean get() = settleMs > 0 || typeMs > 0 || paceMs > 0 || readMs > 0 || shotMs > 0 || ocrMs > 0 || gestureMs > 0

    /** Add segment by segment (negative numbers are treated as 0), for summary purposes. */
    fun plus(o: StepTiming) = StepTiming(
        settleMs + o.settleMs.coerceAtLeast(0), typeMs + o.typeMs.coerceAtLeast(0), paceMs + o.paceMs.coerceAtLeast(0),
        readMs + o.readMs.coerceAtLeast(0), shotMs + o.shotMs.coerceAtLeast(0), ocrMs + o.ocrMs.coerceAtLeast(0),
        gestureMs + o.gestureMs.coerceAtLeast(0),
    )
}
