package com.wangzan101.ultronpro.core.run.record

import com.wangzan101.ultronpro.core.model.usage.TaskCost
import kotlinx.serialization.Serializable

/**
 * A summary of one run is calculated entirely from events in the run record (pure functions, see [of]), and after the transaction is placed, it is not lost due to event cleanup (see [RunMetricsStore]).
 * All times are counted from [RunEvent.TaskStarted]: Previous preparations (loading knowledge, connecting to phone) are not counted.
 *
 * - [totalMs]: starts up to [RunEvent.TaskEnded]; Unfinished ([ended] is false) to the last event.
 * - [firstFeedbackMs]: From the start until the user first sees the actual progress of this run—the earliest model that was actually executed is restored ([[RunEvent.ModelReply.repliedAtMs],
 *   The old record uses its [RunEvent.atMs]): At this point, the interface displays its progress description, tasks to be done, or answers; Or the earliest activity (if playback is done without the model, the first step is completed).
 *   Replies from the reassigned lightweight model do not count (users cannot see it); When the answer is displayed paragraph by paragraph, the first paragraph will appear earlier; if not recorded, it does not count. Neither is null.
 * - [modelCalls]: Number of model reply events, i.e., the number of requests in the main loop (including reassigned lightweight model replies where [lightCalls] is the lightweight model's response);
 *   [callsWithoutUsage] refers to usage not reported by the service provider. token is the sum of these replies ([inputTokens] including [cachedTokens]).
 * - [allCalls] etc.: all metered outer logic calls during operation ([RunEvent.ModelCalls], including bypass calls and outer retrys);
 *   [allHttpCalls] is the actual number of HTTP requests (including internal retransmissions within the adapter); if the old record does not have this, it is null.
 * - [modelMs]: Sum of time taken for each reply request (from last request sent to received); Previously failed requests and avoidances are recorded separately in [retryWaitMs].
 * - [observeMs] / [actMs]: The execution time of top-level tool calls (directly called or playback from the model) is classified by the type specified by the execution entry point: risk is read-only, read-only
 *   (Screen reading, web page reading, listing elements, screenshots, data ......), the rest are operations (tap, input, swipe, open app......). Within a batch of actions and page scripts,
 *   Reads in substeps count as reads, others count as operations, and do not count repeatedly; Inactive control class calls (waiting, asking the user, please confirm, handing over to the user, saying it can't be done) are neither counted as reads nor operations.
 *   [uiWaitMs] is the time each call is intended to stop the rhythm (ToolResult.waitMs, a batch of actions is recorded in the outer layer; If the name is retained, it does not count as an operation;
 *   Wait until the interface stabilizes to check [settleMs].
 * - [settleMs] / [[typeMs] / [paceMs] / [readMs] / [shotMs] / [ocrMs] / [gestureMs]]: Stability or change of the same interface in each step (including sub-steps, each is recorded as its own non-repeatable),
 *   Typing segment by segment, intentionally pausing for rhythm, reading control trees, taking screenshots for models, recognizing text on screen, sum of time for actions themselves (see [StepTiming]); All of this is included in the time spent reading and manipulating,
 *   They don't overlap, used to see where the slower pace is. No previous records had these items set to 0.
 * - [otherMs]: Total time minus model, read, and operations; the rest is spent on waiting for users, retrying backoff, controlling class calls, verification, and other overhead.
 * - [steps]: The number of rounds the main cycle has reached (the highest step number in the response that was actually executed); [observeCalls] / [[actCalls] are read and operated several times (including sub-steps).
 * - [outcome]:[RunEvent.TaskEnded.outcome], unfinished as unfinished; [failKind] is a failure category; [judged] is the outcome where a different judgment is made after submitting the answer.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class RunMetrics(
    val runId: String = "",
    val goal: String = "",
    val startedAtMs: Long = 0,
    val totalMs: Long = 0,
    val ended: Boolean = false,
    val firstFeedbackMs: Long? = null,
    val modelCalls: Int = 0,
    val lightCalls: Int = 0,
    val callsWithoutUsage: Int = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val allCalls: Int? = null,
    val allHttpCalls: Int? = null,
    val allInputTokens: Long? = null,
    val allOutputTokens: Long? = null,
    val modelMs: Long = 0,
    val retryWaitMs: Long = 0,
    val observeMs: Long = 0,
    val actMs: Long = 0,
    val uiWaitMs: Long = 0,
    val settleMs: Long = 0,
    val typeMs: Long = 0,
    val paceMs: Long = 0,
    val readMs: Long = 0,
    val shotMs: Long = 0,
    val ocrMs: Long = 0,
    val gestureMs: Long = 0,
    val observeCalls: Int = 0,
    val actCalls: Int = 0,
    val steps: Int = 0,
    val outcome: String = UNFINISHED,
    val failKind: String? = null,
    val judged: String? = null,
    @kotlinx.serialization.json.JsonNames("deepSeekCost") val cost: TaskCost? = null,
) {
    val otherMs: Long get() = (totalMs - modelMs - observeMs - actMs).coerceAtLeast(0)

    /** Input plus output (cache hits are included in the input). */
    val tokens: Long get() = inputTokens + outputTokens

    /** Completed: Reported success (including those not verified), but after submitting the answer, it was not judged as only partially processed or unable to be completed. */
    val succeeded: Boolean get() = outcome in SUCCESS && judged !in NOT_DONE

    /**
     * Accumulated in event order; [build] Adjustable at any time. The write thread running the record writes and calculates as it goes, so it doesn't have to reread the entire record at the end.
     * Only a few numbers from each tool's result are retained, without the original text.
     */
    class Builder(private val runId: String = "") {
        private class Tool(val step: Int, val source: String, val callId: String?, val durationMs: Long, val waitMs: Long)

        private var goal = ""
        private var started: Long? = null
        private var last = 0L
        private var ended: RunEvent.TaskEnded? = null
        private var firstFeedback: Long? = null
        private var calls = 0
        private var light = 0
        private var noUsage = 0
        private var input = 0L
        private var output = 0L
        private var cached = 0L
        private var all: RunEvent.ModelCalls? = null
        private var modelMs = 0L
        private var retryMs = 0L
        private var steps = 0
        private var judged: String? = null
        private val tools = mutableListOf<Tool>()
        private var parts = StepTiming()
        /** (Source, step, call id) → Activity type (observe / act). */
        private val kinds = HashMap<Triple<String, Int, String?>, String>()

        fun add(e: RunEvent) {
            last = maxOf(last, e.atMs)
            when (e) {
                is RunEvent.TaskStarted -> if (started == null) { started = e.atMs; goal = e.goal.take(GOAL_MAX) }
                is RunEvent.ModelReply -> {
                    calls++
                    if (e.role == ROLE_LIGHT || !e.acted) light++
                    if (e.inputTokens == null && e.outputTokens == null) noUsage++
                    input += e.inputTokens ?: 0
                    output += e.outputTokens ?: 0
                    cached += e.cachedTokens ?: 0
                    modelMs += e.latencyMs.coerceAtLeast(0)
                    retryMs += e.retryWaitMs.coerceAtLeast(0)
                    if (e.acted) {
                        steps = maxOf(steps, e.step)
                        feedback(e.repliedAtMs ?: e.atMs)
                    }
                }
                is RunEvent.ToolResult -> {
                    tools += Tool(e.step, e.source, e.callId, e.durationMs.coerceAtLeast(0), e.waitMs.coerceAtLeast(0))
                    e.timing?.let { parts = parts.plus(it) }
                }
                is RunEvent.Activity -> {
                    kinds[Triple(e.source, e.step, e.callId)] = e.kind
                    feedback(e.atMs)
                }
                is RunEvent.TaskEnded -> if (ended == null) ended = e
                is RunEvent.ModelCalls -> all = e
                is RunEvent.OutcomeJudged -> judged = e.outcome
                else -> Unit
            }
        }

        private fun feedback(at: Long) {
            if (firstFeedback == null || at < firstFeedback!!) firstFeedback = at
        }

        /** Null when no event has started (record opened but not running). */
        fun build(): RunMetrics? {
            val start = started ?: return null
            val end = ended
            val kindOf = { t: Tool -> kinds[Triple(t.source, t.step, t.callId)] }
            val (top, nested) = tools.partition { it.source !in NESTED }
            var observe = 0L
            var act = 0L
            for (t in top) {
                val kind = kindOf(t)
                val inner = nested.filter { it.step == t.step }
                // The time spent on outer calls includes the substep: reads in the substep count as reads, and the rest as operations
                val innerObserve = inner.filter { kindOf(it) == OBSERVE }.sumOf { it.durationMs }.coerceAtMost(t.durationMs)
                when {
                    kind == OBSERVE -> observe += t.durationMs
                    // The waitMs recorded in the outer call is the time after the substep and the interface is waiting according to conditions; it is not inside the substep and does not count as an operation
                    inner.isNotEmpty() -> { observe += innerObserve; act += (t.durationMs - innerObserve - t.waitMs).coerceAtLeast(0) }
                    // Stopping (waitMs) to supplement rhythm counts as waiting, not as an operation
                    kind != null -> act += (t.durationMs - t.waitMs).coerceAtLeast(0)
                    else -> Unit
                }
            }
            val counted = kinds.values
            return RunMetrics(
                runId = runId,
                goal = goal,
                startedAtMs = start,
                totalMs = ((end?.atMs ?: last) - start).coerceAtLeast(0),
                ended = end != null,
                firstFeedbackMs = firstFeedback?.let { (it - start).coerceAtLeast(0) },
                modelCalls = calls,
                lightCalls = light,
                callsWithoutUsage = noUsage,
                inputTokens = input,
                outputTokens = output,
                cachedTokens = cached,
                allCalls = all?.calls,
                allHttpCalls = all?.httpCalls,
                allInputTokens = all?.inputTokens,
                allOutputTokens = all?.outputTokens,
                modelMs = modelMs,
                retryWaitMs = retryMs,
                observeMs = observe,
                actMs = act,
                uiWaitMs = top.sumOf { it.waitMs },
                settleMs = parts.settleMs,
                typeMs = parts.typeMs,
                paceMs = parts.paceMs,
                readMs = parts.readMs,
                shotMs = parts.shotMs,
                ocrMs = parts.ocrMs,
                gestureMs = parts.gestureMs,
                observeCalls = counted.count { it == OBSERVE },
                actCalls = counted.count { it == ACT },
                steps = steps,
                outcome = end?.outcome ?: UNFINISHED,
                failKind = end?.kind,
                judged = judged,
                cost = all?.cost,
            )
        }
    }

    companion object {
        const val UNFINISHED = "unfinished"
        const val GOAL_MAX = 80
        private const val OBSERVE = "observe"
        private const val ACT = "act"
        private const val ROLE_LIGHT = "light"
        /** Substeps wrapped in outer calls: one step in a batch of actions, one action in a page script. */
        private val NESTED = setOf("batch", "script")
        private val SUCCESS = setOf("succeeded", "unverified")
        private val NOT_DONE = setOf("partial", "not_possible")

        /** A summary of a single run; Null when no event is started. */
        fun of(events: List<RunEvent>, runId: String = ""): RunMetrics? = Builder(runId).apply { events.forEach(::add) }.build()
    }
}

/**
 * Summary of multiple runs ([of]): median completion rate, time spent, and first feedback, average round trip count and tokens, and the whereabouts of time (sum of items in total time).
 * The first feedback only takes the median from the run with this item; Not once for null.
 */
data class RunStats(
    val runs: Int,
    val succeeded: Int,
    val medianTotalMs: Long,
    val medianFirstFeedbackMs: Long?,
    val avgModelCalls: Double,
    val avgTokens: Double,
    val totalMs: Long,
    val modelMs: Long,
    val observeMs: Long,
    val actMs: Long,
    val otherMs: Long,
) {
    val successRate: Double get() = if (runs == 0) 0.0 else succeeded.toDouble() / runs

    companion object {
        fun of(runs: List<RunMetrics>): RunStats = RunStats(
            runs = runs.size,
            succeeded = runs.count { it.succeeded },
            medianTotalMs = median(runs.map { it.totalMs }) ?: 0,
            medianFirstFeedbackMs = median(runs.mapNotNull { it.firstFeedbackMs }),
            avgModelCalls = if (runs.isEmpty()) 0.0 else runs.sumOf { it.modelCalls }.toDouble() / runs.size,
            avgTokens = if (runs.isEmpty()) 0.0 else runs.sumOf { it.tokens }.toDouble() / runs.size,
            totalMs = runs.sumOf { it.totalMs },
            modelMs = runs.sumOf { it.modelMs },
            observeMs = runs.sumOf { it.observeMs },
            actMs = runs.sumOf { it.actMs },
            otherMs = runs.sumOf { it.otherMs },
        )

        /** median; For even numbers, take the average of the middle two (round down). Null table is empty. */
        fun median(xs: List<Long>): Long? {
            if (xs.isEmpty()) return null
            val s = xs.sorted()
            val m = s.size / 2
            return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
        }
    }
}
