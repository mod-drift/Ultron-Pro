package com.wangzan101.ultronpro.core.run.record

import com.wangzan101.ultronpro.core.model.usage.TaskCost
import kotlinx.serialization.Serializable

/**
 * The summary of a run is all calculated from the events in the run record (pure function, see [of]), and will not be lost with event cleanup after placement (see [RunMetricsStore]).
 * The time is calculated from [RunEvent.TaskStarted]: previous preparations (loading knowledge, connecting to the mobile phone) are not included.
 *
 * - [totalMs]: Start to [RunEvent.TaskEnded]; not ended ([ended] is false) to the last event.
 * - [firstFeedbackMs]: From the first time the user sees the actual progress of this run - the earliest truly executed model reply is received ([RunEvent.ModelReply.repliedAtMs],
 * The old record uses its [RunEvent.atMs]): At this time, the interface displays its progress description, things to be done or answers; or the earliest activity (when playing back without going through the model, the first step is completed).
 * Replies from the reassigned lightweight model are not counted (cannot be seen by the user); when the reply is displayed paragraph by paragraph, the first paragraph will be earlier and is not recorded, so it is not counted. Neither is null.
 * - [modelCalls]: The number of model response events, that is, the number of requests in the main loop (including the dispatched lightweight model responses, [lightCalls] is the lightweight model among them);
 * [callsWithoutUsage] is one in which the service provider did not report the usage. token is the sum of the usage of these replies ([inputTokens] includes [cachedTokens]).
 * - [allCalls], etc.: All outer logic calls measured during running ([RunEvent.ModelCalls], including bypass calls and outer retries);
 * [allHttpCalls] is the actual number of HTTP requests (including adapter internal resends), and is null if the old record does not have this item.
 * - [modelMs]: The sum of the request time for each reply (from the last request sent to the completion); previous failed requests and backoffs are recorded in [retryWaitMs].
 * - [observeMs] / [actMs]: The execution time of top-level tool calls (direct model adjustment, playback), divided according to the type of activity given by the execution entry: the risk is read-only
 * (Read the screen, read the web page, list elements, take screenshots, look up information...), the rest are operations (click, enter, slide, open the app...). In the outer calls of a batch of actions and page scripts,
 * Reads in sub-steps are counted as reads, and the rest are counted as operations, and are not counted repeatedly; control class calls with no activity (waiting, asking the user, please confirm, handing it to the user, saying it cannot be done) are not counted as reads or operations.
 * [uiWaitMs] is the time when the rhythm is intentionally stopped for each call (ToolResult.waitMs, a batch of actions are recorded in the outer layer; the name remains the old one), and does not count as an operation;
 * Wait for the interface to stabilize and check [settleMs].
 * - [settleMs] / [typeMs] / [paceMs] / [readMs] / [shotMs] / [ocrMs] / [gestureMs]: Wait for the interface to be stable or change in each step (including sub-steps, note each without repetition),
 * The sum of the time for typing paragraph by paragraph, deliberately stopping for rhythm, reading the control tree, taking screenshots to the model, recognizing text on the screen, and the action itself (see [StepTiming]); are all included in the time spent reading and operating,
 * Do not overlap each other, used to see where the slowness is. Old records without these items are 0.
 * - [otherMs]: The total time minus model, read, and operation, and the rest is waiting for users, retry backoff, control class calls, verification, and other overhead.
 * - [steps]: Which round does the main loop go to (the largest step number in the response that is actually executed); [observeCalls] / [actCalls] refers to how many times the reading and operation have been performed (including sub-steps).
 * - [outcome]: [RunEvent.TaskEnded.outcome], unfinished if not completed; [failKind] is the category of failure; [judged] is the outcome of another judgment after handing in the answer.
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

    /** Completed: The application was successful (including those that could not be verified). After submitting the answer, it was not judged that it was only partially completed or could not be completed. */
    val succeeded: Boolean get() = outcome in SUCCESS && judged !in NOT_DONE

    /**
     * Accumulated in the order of events; [build] can be adjusted at any time. The writing thread running the record uses it to calculate as it writes, without having to reread the entire record at the end.
     * Only a few numbers of the results of each tool are retained, and the original text is not retained.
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
        /** (source, step, call id) → activity type (observe / act). */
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

        /** It is null when there is no start event (recording is started but not running). */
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
                // The time-consuming outer layer is already staggered: reading in the substep, remaining calculation
                val innerObserve = inner.filter { kindOf(it) == OBSERVE }.sumOf { it.durationMs }.coerceAtMost(t.durationMs)
                when {
                    kind == OBSERVE -> observe += t.durationMs
                    // The waitMs that you call on the outer layer is the time of the interface, which is not in the substep, and is not operational
                    inner.isNotEmpty() -> { observe += innerObserve; act += (t.durationMs - innerObserve - t.waitMs).coerceAtLeast(0) }
                    // The pauses (waitMs) added to the rhythm are considered waiting, not operations.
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
        /** A substep included in an outer call: a step in a batch of actions, an action in a page script. */
        private val NESTED = setOf("batch", "script")
        private val SUCCESS = setOf("succeeded", "unverified")
        private val NOT_DONE = setOf("partial", "not_possible")

        /** Summary of a run; null if there is no start event. */
        fun of(events: List<RunEvent>, runId: String = ""): RunMetrics? = Builder(runId).apply { events.forEach(::add) }.build()
    }
}

/**
 * Summary of multiple runs ([of]): completion rate, median time and first feedback, average number of round trips and tokens, and the direction of time (the sum of each item accounts for the total time).
 * The first feedback only takes the median of the runs with this item; it is not null even once.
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

        /** Median; for even numbers, take the average of the middle two (rounded down). An empty table is null. */
        fun median(xs: List<Long>): Long? {
            if (xs.isEmpty()) return null
            val s = xs.sorted()
            val m = s.size / 2
            return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
        }
    }
}
