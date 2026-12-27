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

/** An event in the running log; The event is a line in events.jsonl, with the `type` field distinguishing types. */
@Serializable
sealed interface RunEvent {
    val atMs: Long

    /** Frames before and after a single screen action executed. Missing images are kept null, and adjacent screenshots are not used as spoofing; It is unrelated to route re-execution. */
    @Serializable @SerialName("task_playback")
    data class TaskPlayback(
        override val atMs: Long, val step: Int, val tool: String, val callId: String,
        val beforeId: Int?, val afterId: Int?, val mark: PlaybackMark? = null,
        val succeeded: Boolean = true, val source: String = "model",
    ) : RunEvent

    /**
     * [[origin] Who initiated this run (lowercase `RunOrigin`); Don't write anything initiated on your phone. [stepLimit] is null when unrestricted.
     * [tokenBudget] is reserved only for reading old records (earlier task-level token budget), and is no longer written now.
     */
    @Serializable @SerialName("task_started")
    data class TaskStarted(
        override val atMs: Long, val goal: String, val model: String,
        val origin: String? = null, val stepLimit: Int? = null, val tokenBudget: Long? = null,
    ) : RunEvent

    /** The system prompt and tool definition summary sent to the model in this task ([com.wangzan101.ultronpro.core.prompt.PromptVersion]). */
    @Serializable @SerialName("prompt_version")
    data class PromptVersion(override val atMs: Long, val hash: String) : RunEvent

    /** Quantity or boundary progress; If the total is unknown, [total] is null, and [boundary] is the most recently confirmed location, date, or entry. */
    @Serializable
    data class Progress(val name: String, val done: Int? = null, val total: Int? = null, val boundary: String? = null)

    /**
     * [fallback] indicates that no standards were listed, and [criteria] is just the user's original words. Ongoing progress updates also reuse this event:
     * [progress] is the most recently confirmed quantity/boundary, [complete] indicates that all criteria have been satisfied or quantity has been reached, and the main loop ends accordingly.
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

    /** [tool]/[argsJson] is the call actually executed in this round; Parameter has been anxious. */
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
        /** From the last request to the reply received; Previously failed requests and avoidances are recorded separately in [retryWaitMs]. */
        val latencyMs: Long = 0,
        /** The model used in practice this time; null = master model. */
        val model: String? = null,
        /** When the division of labor between large and small models is active: main / light / light_rejected (the response for the lightweight model was not executed, so the main model was asked instead); Otherwise, null. */
        val role: String? = null,
        /** Which model group the members actually answering belong to; Single model is null. */
        val group: String? = null,
        /** Time spent before retrying: the failed requests plus the back-off wait. */
        val retryWaitMs: Long = 0,
        /**
         * The moment the reply is received: the explanation for this step, what to do, or answer is displayed on the interface (the reply with the call is only remembered after execution, [atMs] is later than that).
         * The lightweight model that was reassigned is not in the replies or old records.
         */
        val repliedAtMs: Long? = null,
    ) : RunEvent {
        /** This reply really drove this step (the lightweight model replies that were reassigned do not count). */
        val acted: Boolean get() = role != "light_rejected"
    }

    /** [resultJson] Includes the guardian's conclusion, record the entire entry; Only words exceeding [MAX_RESULT] will be truncated and marked. */
    @Serializable @SerialName("tool_result")
    data class ToolResult(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val resultJson: String,
        val changed: Boolean?,
        val screenshotId: Int?,
        /** Tool execution takes time, including within ports and other interfaces is stable; Excluding waiting users (confirmation, follow-up, takeover). */
        val durationMs: Long = 0,
        /** Among them, the interface is stable (the port only has a value when it can be timed), and the time to intentionally pause for rhythm (if you don't get enough of a page, you make up for the pause when you change pages). */
        val waitMs: Long = 0,
        /** model | batch | replay | Actions in script(web_script) */
        val source: String = "model",
        /** The id called by the model this time; The route matches the action with its result accordingly. */
        val callId: String? = null,
        /** This step is time-consuming to break down (only after the execution entry is called; All are zeros, not remembered). */
        val timing: StepTiming? = null,
    ) : RunEvent

    /** The playback route progresses to step [step]/[total]; [matched] is false means the model is returned here. */
    @Serializable @SerialName("replay")
    data class Replay(override val atMs: Long, val routeId: String, val step: Int, val total: Int, val matched: Boolean, val detail: String) : RunEvent

    /** A group of movements reaches step [step]/[total]; [stopped] [reason] explains why it stopped here. */
    @Serializable @SerialName("batch")
    data class Batch(override val atMs: Long, val step: Int, val total: Int, val stopped: Boolean, val reason: String?) : RunEvent

    /**
     * The target element and its preceding and backtracking anchors during a write operation (after truncating the tool result, the element list is incomplete, so the route depends on it); [argsJson] Desensitized.
     * [effective]: OK and the interface changes, either input readback is consistent, or startup succeeds. [callId] is the same as [ToolResult.callId] in the same call;
     * [protected]: The screen before the action is protected by the system for screenshot protection.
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
        /** If you cannot get the goal or anchor point of this step (the sub-step in the batch of steps); The route must not be skipped; the entire route must be forgotten. */
        val incomplete: Boolean = false,
    ) : RunEvent

    /**
     * Saved a frame (for visualization: replay, screenshot from source): [step] step [mediaId]], [[place] where you were at that time (package name or "website domain").
     * In the old record, it was screen_saved (replaced with this one when reading).
     */
    @Serializable @SerialName("media")
    data class Media(override val atMs: Long, val mediaId: Int, val step: Int, val place: String?) : RunEvent

    /**
     * An observation recorded in the evidence ledger (see [com.wangzan101.ultronpro.core.screen.observation.Observation]): The original text has been desensitized and truncated, just like the entry in the runtime ledger,
     * The review rebuilt the ledger as it was. [id] is the account number (the answer source is pointed back to it); [kind] is the kind of observation, [source] is the ability to give it.
     * [inputs], [[focused] were the characters in the input box at that time (used to distinguish input box echo; null when reading page content).
     * In the old record, it was screen_text (only the reading interface and the entire main text were recorded; when reading, switch to this type, with [id] set to 0).
     */
    @Serializable @SerialName("observed")
    data class Observed(
        override val atMs: Long, val step: Int, val text: String, val id: Int = 0, val kind: String = ObsKind.Read.wire,
        val source: String? = null, val place: Place? = null, val title: String? = null,
        val inputs: List<String>? = null, val focused: String? = null, val untrusted: Boolean = false,
    ) : RunEvent {
        /** Switch back to an observation line. */
        fun observation() = Observation(ObsKind.ofWire(kind) ?: ObsKind.Read, text, source, place, title,
            trust = if (untrusted) Trust.Untrusted else Trust.Trusted, inputs = inputs?.let { InputHints(it, focused) }, step = step, atMs = atMs, id = id)

        companion object {
            /** An observation recorded in the ledger. */
            fun of(o: Observation) = Observed(o.atMs, o.step, o.text, o.id, o.kind.wire, o.source, o.place, o.title,
                o.inputs?.names, o.inputs?.focused, o.trust == Trust.Untrusted)
        }
    }

    /** Progress of an actual tool call. Read-type displays can be merged, while action classes are displayed one by one; [obsIds] points to the original text read at this step, and [title] is the title of the page you read. */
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
        /** This call failed ([effect] is an error code, only for developers). */
        val failed: Boolean = false,
        /** Irreversible determination recognizes this as an external action (send, submit); After stopping, he explained what he had done, and counted the times he sent it. */
        val outward: Boolean = false,
        /** This time, the external MCP connector that was called (the name in the configuration); If not moved, the MCP is null. */
        val mcpConnector: String? = null,
    ) : RunEvent

    @Serializable @SerialName("state")
    data class State(override val atMs: Long, val name: String, val detail: String) : RunEvent {
        /** The interface follows several states by name (interjection coordination); The rest of the names only enter the records and timeline. */
        companion object {
            /** interrupt and withdraw the reply you were saying; [detail] is the part that has already been spoken. */
            const val REPLY_INTERRUPTED = "reply_interrupted"
            /** By the time I interrupt, the reply has already been finished; [detail] is that reply. */
            const val REPLY_FINISHED_BEFORE_STEER = "reply_finished_before_steer"
            /** Interjection has been handed over to the model; [detail] is the message number of the interjection. */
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
     * An approval conclusion for an external, irreversible, or costly action (code judgment, not model self-statement). [source] Who initiated it (model / batch / script / replay);
     * [payment] is true and costs money for this step (only user consent is required when asked); [decision] allowed / required / mismatch / denied。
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
     * The literal check of the final answer (answer at step [[[0]]): [claims] refers to the number of facts in the answer that can be verified, and [unmatched] refers to the few places not found in the material read;
     * [outward] indicates that this task has done external or irreversible actions (hence the verification model was requested).
     */
    @Serializable @SerialName("answer_check")
    data class AnswerCheck(override val atMs: Long, val step: Int, val claims: Int, val unmatched: List<String>, val outward: Boolean = false) : RunEvent

    /** Among the answers submitted, there were several points that were returned once but still did not match or were marked as unconfirmed. */
    @Serializable @SerialName("unconfirmed")
    data class Unconfirmed(override val atMs: Long, val step: Int, val items: List<String>) : RunEvent

    /** The source of the answer found by the code in the evidence ledger (app or webpage, step number, screenshot of that step); Use it for the "Source" section on the interface. */
    @Serializable @SerialName("sources")
    data class Sources(override val atMs: Long, val items: List<com.wangzan101.ultronpro.core.safety.verify.AnswerSource>) : RunEvent

    /** [step]: The final answer to which step is being verified (in the old record, this was a finish call; This event may have occurred before that reply, or after it); The old record did not. */
    @Serializable @SerialName("verifier")
    data class Verifier(override val atMs: Long, val verdict: String, val detailJson: String, val step: Int? = null) : RunEvent

    /** The entries actually listed in the memory block of this task (code records, not model self-states). */
    @Serializable @SerialName("memory_used")
    data class MemoryUsed(override val atMs: Long, val ids: List<String>) : RunEvent

    /** The Agent saved a memory_save entry; [status] is active / pending. */
    @Serializable @SerialName("memory_saved")
    data class MemorySaved(override val atMs: Long, val id: String, val kind: String, val status: String) : RunEvent

    /** Personal skills used: [how] = viewed (Agent viewed it with skill_read); The old record also had injected (which previously injected the full text into the task), so it was still used during read. */
    @Serializable @SerialName("skill_used")
    data class SkillUsed(override val atMs: Long, val name: String, val how: String) : RunEvent

    @Serializable @SerialName("compressed")
    data class Compressed(override val atMs: Long, val foldedSteps: Int) : RunEvent

    /** [outcome]:succeeded / unverified / failed / cancelled / error; [kind] is the failure category (lowercase FailKind), the rest are null, which the old record did not have. */
    @Serializable @SerialName("task_ended")
    data class TaskEnded(override val atMs: Long, val outcome: String, val answerOrReason: String, val kind: String? = null) : RunEvent

    /**
     * Total model calls measured during this operation (see [com.wangzan101.ultronpro.core.model.usage.RunUsageTally]).
     * [calls] is the number of outer logic calls, including intent judgment, verification, image viewing, compression, and other bypass calls, as well as outer failure retries;
     * [httpCalls] is the actual number of inference requests passed to the HTTP client, including compatibility retransmissions within the adapter. The old record did not have this and cannot be inferred backward from [[[1]].
     * [unreported] / [httpUnreported] are the number of logical calls without reported usage and the actual number of requests without a final usage, respectively; tokens for failed requests are not estimated.
     * Record a note at the end, after [TaskEnded]; Outcome determination after submitting answers and memory extraction are not included (both the token usage page counts).
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Serializable @SerialName("model_calls")
    data class ModelCalls(
        override val atMs: Long, val calls: Int, val unreported: Int, val inputTokens: Long, val outputTokens: Long, val cachedTokens: Long,
        val httpCalls: Int? = null, val httpUnreported: Int? = null,
        /** Cost estimation (see [com.wangzan101.ultronpro.core.model.usage.RunCost]); In the old record, it was called deepSeekCost, read as usual. */
        @kotlinx.serialization.json.JsonNames("deepSeekCost") val cost: TaskCost? = null,
    ) : RunEvent

    /**
     * After providing the answer to the user, the model is asked to determine the outcome for this run based on the user's desired result (see [com.wangzan101.ultronpro.core.agent.OutcomeJudge]):
     * [outcome] means done / partial / not_possible / unknown (not judged); [reason] In a word, what is missing? Write after [TaskEnded]; The old record did not.
     */
    @Serializable @SerialName("outcome")
    data class OutcomeJudged(override val atMs: Long, val outcome: String, val reason: String = "", val model: String? = null) : RunEvent

    companion object {
        const val MAX_FIELD = 2000

        /** The upper limit of the tool's results: far greater than a screen of element lists, just to block abnormally large output and overload record files and memory. */
        const val MAX_RESULT = 100_000

        val json = Json { classDiscriminator = "type"; ignoreUnknownKeys = true }

        fun encode(e: RunEvent): String = json.encodeToString(serializer(), e)

        /** A single line of record; Events before the change (screen_text, screen_saved) are first replaced with the current form before reading. */
        fun decode(line: String): RunEvent = json.decodeFromJsonElement(serializer(), LegacyEvents.upgrade(json.parseToJsonElement(line)))

        /** The place in the runtime log states: App is the package name, and the site is the "Website Domain" (same usage as previous records). */
        fun placeLabel(p: Place?): String? = p?.let { if (it.kind == com.wangzan101.ultronpro.core.screen.observation.PlaceKind.Site) "Website ${it.name}" else it.name }

        fun clip(s: String): String = if (s.length <= MAX_FIELD) s else s.takeWhole(MAX_FIELD) + "… (truncated)"

        fun clipResult(s: String): String =
            if (s.length <= MAX_RESULT) s else s.takeWhole(MAX_RESULT) + "… (Shortened, original length ${s.length} characters)"
    }
}

/** run.json Content: A summary of a single run, accumulated from events. */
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
    /** The outcome of the judgment after submitting the answer ([RunEvent.OutcomeJudged.outcome]); No verdicts (failed, canceled, old record) are null. */
    val judged: String? = null,
    val steps: Int = 0,
    /** The maximum number of steps for this run (see [RunEvent.TaskStarted.stepLimit]); Old records or not restricted to null. */
    val stepLimit: Int? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedTokens: Int = 0,
    /** Who initiated it (see [RunEvent.TaskStarted.origin]); Initiated on the phone is empty. */
    val origin: String? = null,
) {
    /** Count an event in the summary. */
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
 * In the time required for a one-step tool call, each segment: [settleMs] etc. interface stability and interface changes; [typeMs] Typing paragraph by paragraph; [paceMs] indicates a deliberate pause in the rhythm
 * (Pause before actions, spacing external actions, pauses when completing webpage entries in the app, same as [RunEvent.ToolResult.waitMs]); [readMs] Read the control tree;
 * [shotMs] Screenshot for the model; [ocrMs] Recognize text on the screen; [gestureMs] The action itself (injecting gestures, keys). are all contained within durationMs and do not overlap
 * (Screen reading in the waiting interface counts only as waiting interface); The rest was to find controls, verify, and assemble results. Each step is recorded separately; the outer layer does not include the steps of the child.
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

    /** Add segment by segment (negative numbers as 0), summarize for use. */
    fun plus(o: StepTiming) = StepTiming(
        settleMs + o.settleMs.coerceAtLeast(0), typeMs + o.typeMs.coerceAtLeast(0), paceMs + o.paceMs.coerceAtLeast(0),
        readMs + o.readMs.coerceAtLeast(0), shotMs + o.shotMs.coerceAtLeast(0), ocrMs + o.ocrMs.coerceAtLeast(0),
        gestureMs + o.gestureMs.coerceAtLeast(0),
    )
}
