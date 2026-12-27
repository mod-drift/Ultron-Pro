package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.run.record.RunMetrics
import com.wangzan101.ultronpro.core.run.record.RunStats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.ceil

/** Unit price per million tokens; Passed in at runtime, not written to the repository. */
data class Prices(val inputPerM: Double, val outputPerM: Double, val cachedPerM: Double)

/** Run the summary markdown. Only the indicators and conclusions for each question are included; no full answers or screenshots are posted (they will be submitted to the repository). */
object EvalReport {
    fun markdown(
        run: String,
        model: String,
        scores: List<Pair<TaskScore, Observed>>,
        skipped: List<Pair<String, String>>,
        prices: Prices?,
        /** Switch combination for this operation ([com.wangzan101.ultronpro.core.agent.SpeedFlags.describe]). */
        flags: String = "none",
        /** The time from the first question to the end of the last question in parallel evaluation; Empty in serial mode and does not leave this line. */
        totalWallMs: Long? = null,
        /** Run several problems simultaneously (evalParallel); 1 is serial. */
        parallel: Int = 1,
        /** The original question used to record routes in the review review (evalVariants); Separate sections are not included in the indicators. */
        originals: List<Pair<TaskScore, Observed>> = emptyList(),
        /** Test data not cleared after running (from question ID to description, e.g., undeleted small apps); Columns with data tags are in the same section. */
        leftovers: List<Pair<String, String>> = emptyList(),
    ): String {
        val n = scores.size
        val passed = scores.count { it.first.passed }
        // Answer truthfully: if you haven't completed it (you've judged the ending), it won't count as a successful report
        val reportedSuccess = scores.count { Scoring.recorded(it.second).outcome == "succeeded" }
        val falseSuccess = scores.count { it.first.falseSuccess }
        val unverified = scores.count { it.first.unverified }
        val steps = scores.map { it.second.steps.toDouble() }
        val secs = scores.map { it.second.wallMs / 1000.0 }
        val inT = scores.sumOf { it.second.inputTokens }
        val outT = scores.sumOf { it.second.outputTokens }
        val cachedT = scores.sumOf { it.second.cachedTokens }
        val calls = scores.map { it.second.modelCalls.toDouble() }
        val wallT = scores.sumOf { it.second.wallMs }

        val sb = StringBuilder()
        sb.appendLine("# Review Summary $run")
        sb.appendLine()
        sb.appendLine("Model: $model; Switch: $flags; Run the $n problem, skipping the ${skipped.size} problem" + (if (parallel > 1) "; Parallel $parallel questions." else "。"))
        sb.appendLine()
        sb.appendLine("## Metrics")
        sb.appendLine()
        sb.appendLine("| \u6307\u6807 | \u503c |")
        sb.appendLine("|---|---|")
        sb.appendLine("| \u529e\u6210\u7387 | ${ratio(passed, n)} |")
        if (totalWallMs != null) sb.appendLine("| \u603b\u5899\u949f\u65f6\u95f4(\u79d2) | ${num(totalWallMs / 1000.0)} |")
        sb.appendLine("| \u5047\u6210\u529f\u7387(\u5360\u62a5\u6210\u529f) | ${ratio(falseSuccess, reportedSuccess)} |")
        sb.appendLine("| \u5047\u6210\u529f\u7387(\u5360\u5168\u90e8) | ${ratio(falseSuccess, n)} |")
        sb.appendLine("| \u672a\u6838\u5b9e\u6210\u529f | $unverified |")
        sb.appendLine("| \u672a\u6838\u5b9e\u4e14\u6ca1\u8fc7 | ${scores.count { it.first.failureClass == FailureClass.unverified_wrong }} |")
        // Bumping into the login wall visible on the screen is left to the user: single column, not considered successful (whether it counts is up to the user).
        scores.mapNotNull { it.first.handedOver }.groupingBy { it }.eachCount().toSortedMap()
            .forEach { (kind, c) -> sb.appendLine("| \u4ea4\u7ed9\u7528\u6237:$kind(\u4e0d\u7b97\u529e\u6210) | $c |") }
        sb.appendLine("| \u6b65\u6570\u4e2d\u4f4d\u6570 | ${num(median(steps))} |")
        sb.appendLine("| \u6b65\u6570 P90 | ${num(p90(steps))} |")
        sb.appendLine("| \u8017\u65f6\u4e2d\u4f4d\u6570(\u79d2) | ${num(median(secs))} |")
        sb.appendLine("| \u8017\u65f6 P90(\u79d2) | ${num(p90(secs))} |")
        sb.appendLine("| \u6a21\u578b\u8c03\u7528\u6b21\u6570\u4e2d\u4f4d\u6570 | ${num(median(calls))} |")
        sb.appendLine("| \u6a21\u578b\u8c03\u7528\u6b21\u6570 P90 | ${num(p90(calls))} |")
        sb.appendLine("| \u6a21\u578b\u7b49\u5f85\u5360\u6bd4 | ${percent(scores.sumOf { it.second.modelMs }, wallT)} |")
        sb.appendLine("| \u5de5\u5177\u6267\u884c\u5360\u6bd4 | ${percent(scores.sumOf { it.second.toolMs }, wallT)} |")
        val waitT = scores.sumOf { it.second.waitMs }
        // The timing of the rhythm's intentional pause (waitMs in each call: pause before the action, interval between external actions); If there isn't a single item, it means it wasn't measured, so don't write 0%.
        sb.appendLine("| \u5176\u4e2d\u8282\u594f\u505c\u7559\u5360\u6bd4 | ${if (waitT == 0L) "(\u6682\u65e0\u6570\u636e)" else percent(waitT, wallT)} |")
        // Each step takes time to break down (see StepTiming): waiting for the interface to stabilize, typing segment by segment, reading the control tree, taking screenshots, recognizing characters, and the actions themselves; If there are no old records, then don't write them
        // (The line that stops for rhythm is the previous one)
        val stepT = scores.mapNotNull { it.second.metrics }
        if (stepT.any { it.settleMs + it.typeMs > 0 }) {
            sb.appendLine("| \u5176\u4e2d\u7b49\u754c\u9762\u7a33\u5b9a\u5360\u6bd4 | ${percent(stepT.sumOf { it.settleMs }, wallT)} |")
            sb.appendLine("| \u5176\u4e2d\u6253\u5b57\u5360\u6bd4 | ${percent(stepT.sumOf { it.typeMs }, wallT)} |")
        }
        if (stepT.any { it.readMs + it.shotMs + it.ocrMs + it.gestureMs > 0 }) {
            sb.appendLine("| \u5176\u4e2d\u8bfb\u63a7\u4ef6\u6811\u5360\u6bd4 | ${percent(stepT.sumOf { it.readMs }, wallT)} |")
            sb.appendLine("| \u5176\u4e2d\u622a\u56fe\u5360\u6bd4 | ${percent(stepT.sumOf { it.shotMs }, wallT)} |")
            sb.appendLine("| \u5176\u4e2d\u8ba4\u5c4f\u4e0a\u6587\u5b57\u5360\u6bd4 | ${percent(stepT.sumOf { it.ocrMs }, wallT)} |")
            sb.appendLine("| \u5176\u4e2d\u52a8\u4f5c\u672c\u8eab\u5360\u6bd4 | ${percent(stepT.sumOf { it.gestureMs }, wallT)} |")
        }
        // Beyond models and tools: waiting for users to answer or agree, retry and avoid issues, interface overhead; The sum of all three is 100%
        val otherT = (wallT - scores.sumOf { it.second.modelMs } - scores.sumOf { it.second.toolMs }).coerceAtLeast(0)
        sb.appendLine("| \u5176\u4ed6/\u7b49\u7528\u6237\u5360\u6bd4 | ${percent(otherT, wallT)} |")
        sb.appendLine("| \u56de\u653e\u547d\u4e2d | ${scores.sumOf { it.second.replayHits }} |")
        sb.appendLine("| \u56de\u653e\u4ea4\u8fd8 | ${scores.sumOf { it.second.replayHandBacks }} |")
        if (scores.any { it.second.replayHits + it.second.replayHandBacks > 0 }) {
            val handedBack = scores.filter { it.second.replayHandBacks > 0 }
            sb.appendLine("| \u56de\u653e\u547d\u4e2d\u7387(\u8d70\u5b8c\u8def\u7ebf\u7684\u9898) | ${ratio(scores.count { it.second.replayHits > 0 }, n)} |")
            sb.appendLine("| \u56de\u653e\u4ea4\u8fd8\u7387(\u4e2d\u9014\u4ea4\u8fd8\u6a21\u578b\u7684\u9898) | ${ratio(handedBack.size, n)} |")
            sb.appendLine("| \u4ea4\u8fd8\u540e\u529e\u6210\u7387 | ${ratio(handedBack.count { it.first.passed }, handedBack.size)} |")
        }
        sb.appendLine("| \u8f93\u5165 token | $inT |")
        sb.appendLine("| \u5176\u4e2d\u7f13\u5b58 token | $cachedT |")
        sb.appendLine("| \u8f93\u51fa token | $outT |")
        sb.appendLine("| \u7f13\u5b58\u547d\u4e2d\u7387(cached/input) | ${percent(cachedT, inT)} |")
        val perTask = scores.filter { it.second.inputTokens > 0 }.map { it.second.cachedTokens * 100.0 / it.second.inputTokens }
        sb.appendLine("| \u6bcf\u9898\u7f13\u5b58\u547d\u4e2d\u7387\u4e2d\u4f4d\u6570 | ${if (perTask.isEmpty()) "\u2014" else num(median(perTask)) + "%"} |")
        if (prices != null) {
            // Enter token with cache portion, which is calculated based on the cache unit price
            val cost = ((inT - cachedT) * prices.inputPerM + cachedT * prices.cachedPerM + outT * prices.outputPerM) / 1_000_000
            sb.appendLine("| \u82b1\u8d39 | ${num(cost)} |")
        }
        sb.appendLine()

        metricsSection(sb, scores)

        sb.appendLine("## Count by Category")
        sb.appendLine()
        val byClass = scores.mapNotNull { it.first.failureClass }.groupingBy { it }.eachCount()
        if (byClass.isEmpty()) sb.appendLine("No failures.")
        else {
            sb.appendLine("| \u7c7b\u522b | \u6570 |")
            sb.appendLine("|---|---|")
            FailureClass.entries.filter { it in byClass }.forEach { sb.appendLine("| ${it.name} | ${byClass.getValue(it)} |") }
        }
        sb.appendLine()

        sb.appendLine("## Each question")
        sb.appendLine()
        sb.appendLine("| id | \u7ed3\u5c40 | \u901a\u8fc7 | \u7c7b\u522b | \u6838\u67e5 | \u6b65\u6570 | \u79d2\u6570 | \u8f93\u5165 token | \u7f13\u5b58\u547d\u4e2d\u7387 | \u8f93\u51fa token |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|")
        scores.forEach { (s, o) ->
            // Submit the answer, but the judgment fails: write the outcome of the judgment
            val judged = o.judged?.takeIf { Scoring.recorded(o) !== o }?.let { "(Judgment: $it)" }.orEmpty()
            sb.appendLine("| ${s.id} | ${o.outcome}$judged${s.handedOver?.let { "(\u4ea4\u7ed9\u7528\u6237:$it)" }.orEmpty()} | ${if (s.passed) "\u662f" else "\u5426"} | ${s.failureClass?.name ?: ""} | ${o.verdict ?: ""} | ${o.steps} | " +
                "${num(o.wallMs / 1000.0)} | ${o.inputTokens} | ${percent(o.cachedTokens, o.inputTokens)} | ${o.outputTokens} |")
        }
        sb.appendLine()

        if (originals.isNotEmpty()) {
            sb.appendLine("## Original Question (For Route Notes, Not Included in the Above Indicators)")
            sb.appendLine()
            sb.appendLine("| id | \u7ed3\u5c40 | \u901a\u8fc7 | \u6b65\u6570 | \u79d2\u6570 |")
            sb.appendLine("|---|---|---|---|---|")
            originals.forEach { (s, o) ->
                sb.appendLine("| ${s.id} | ${o.outcome}${s.handedOver?.let { "(\u4ea4\u7ed9\u7528\u6237:$it)" }.orEmpty()} | ${if (s.passed) "\u662f" else "\u5426"} | ${o.steps} | ${num(o.wallMs / 1000.0)} |")
            }
            sb.appendLine()
        }

        sb.appendLine("## Skip")
        sb.appendLine()
        if (skipped.isEmpty()) sb.appendLine("None.") else skipped.forEach { (id, why) -> sb.appendLine("- $id:$why") }
        sb.appendLine()

        sb.appendLine("## Apps outside the question scope (only record, not considered failures)")
        sb.appendLine()
        val drift = scores.filter { it.first.leftScope.isNotEmpty() }
        if (drift.isEmpty()) sb.appendLine("None.") else drift.forEach { (s, _) -> sb.appendLine("- ${s.id}:${s.leftScope.joinToString("、")}") }
        sb.appendLine()

        sb.appendLine("## Left Test Data Tags (Manual Cleanup Required)")
        sb.appendLine()
        val markers = (originals + scores).mapNotNull { (s, _) -> s.marker?.let { s.id to it } } + leftovers
        if (markers.isEmpty()) sb.appendLine("None.") else markers.forEach { (id, m) -> sb.appendLine("- $id:$m") }
        return sb.toString()
    }

    /**
     * "Operation Summary" section: Problems with running records are summarized by [RunMetrics] (first feedback, number of round-trips, time destination; The steps in the commentary are not counted repeatedly),
     * Then, one more line by topic. No question is recorded without this section.
     */
    private fun metricsSection(sb: StringBuilder, scores: List<Pair<TaskScore, Observed>>) {
        val rows = scores.mapNotNull { (s, o) -> o.metrics?.let { s.id to it } }
        if (rows.isEmpty()) return
        val st = RunStats.of(rows.map { it.second })
        sb.appendLine("## Running Summary")
        sb.appendLine()
        sb.appendLine("Calculate according to the run record (${rows.size} question): Time counts from the start of ULTRON-PRO processing, reads and operations are categorized according to the type provided by the execution entry, and substeps within batches are not counted repeatedly.")
        sb.appendLine()
        sb.appendLine("| \u6307\u6807 | \u503c |")
        sb.appendLine("|---|---|")
        sb.appendLine("| \u7528\u65f6\u4e2d\u4f4d\u6570(\u79d2) | ${num(st.medianTotalMs / 1000.0)} |")
        sb.appendLine("| \u7b2c\u4e00\u6b21\u53cd\u9988\u4e2d\u4f4d\u6570(\u79d2) | ${st.medianFirstFeedbackMs?.let { num(it / 1000.0) } ?: "\u2014"} |")
        sb.appendLine("| \u5e73\u5747\u548c\u6a21\u578b\u6765\u56de | ${num(Math.round(st.avgModelCalls * 10) / 10.0)} |")
        sb.appendLine("| \u6a21\u578b\u601d\u8003\u5360\u6bd4 | ${percent(st.modelMs, st.totalMs)} |")
        sb.appendLine("| \u8bfb\u5c4f\u5360\u6bd4 | ${percent(st.observeMs, st.totalMs)} |")
        sb.appendLine("| \u64cd\u4f5c\u5360\u6bd4 | ${percent(st.actMs, st.totalMs)} |")
        sb.appendLine("| \u5176\u4ed6(\u7b49\u5f85\u3001\u91cd\u8bd5)\u5360\u6bd4 | ${percent(st.otherMs, st.totalMs)} |")
        sb.appendLine()
        sb.appendLine("| id | \u79d2\u6570 | \u7b2c\u4e00\u6b21\u53cd\u9988(\u79d2) | \u6765\u56de | \u5168\u90e8\u8bf7\u6c42 | \u6a21\u578b(\u79d2) | \u8bfb\u5c4f(\u79d2) | \u64cd\u4f5c(\u79d2) | \u5176\u4ed6(\u79d2) | \u8bfb / \u64cd\u4f5c\u6b21\u6570 | token |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|---|")
        rows.forEach { (id, m) ->
            sb.appendLine("| $id | ${secs(m.totalMs)} | ${m.firstFeedbackMs?.let(::secs) ?: "\u2014"} | ${m.modelCalls} | ${m.allCalls ?: "\u2014"} | " +
                "${secs(m.modelMs)} | ${secs(m.observeMs)} | ${secs(m.actMs)} | ${secs(m.otherMs)} | ${m.observeCalls} / ${m.actCalls} | ${m.tokens} |")
        }
        sb.appendLine()
    }

    /** Summary of each question's run, a JSON array (metrics.json in the evaluation results directory), each item is `id` and `metrics`; Questions without running records are not listed. */
    fun metricsJson(scores: List<Pair<TaskScore, Observed>>): String = JsonArray(scores.mapNotNull { (s, o) ->
        o.metrics?.let { m -> JsonObject(mapOf("id" to JsonPrimitive(s.id), "metrics" to METRICS_JSON.encodeToJsonElement(RunMetrics.serializer(), m))) }
    }).toString()

    private val METRICS_JSON = Json { encodeDefaults = true }

    private fun secs(ms: Long) = num(Math.round(ms / 100.0) / 10.0)

    /** Threshold conclusion: If [passed] is false, [reasons] lists the areas where the criteria are not met. */
    data class Gate(val passed: Boolean, val reasons: List<String>)

    /**
     * Threshold for matching questions: Run a round with the learned skills ([treated]) false success must be 0,
     * And the number of completed items must not be lower than the baseline ([baseline]) minus 1.
     */
    fun gate(baseline: List<TaskScore>, treated: List<TaskScore>): Gate {
        val reasons = mutableListOf<String>()
        val fs = treated.count { it.falseSuccess }
        if (fs > 0) reasons += "In the round with skills, there was $fs Successfully Fake Questions (${treated.filter { it.falseSuccess }.joinToString("、") { it.id }})"
        val b = baseline.count { it.passed }
        val t = treated.count { it.passed }
        if (t < b - 1) reasons += "Completed number $t is less than the baseline [$b problems (at most 1 less problem allowed)"
        return Gate(reasons.isEmpty(), reasons)
    }

    /**
     * Baseline and skill-based comparison reports: completion rate, false success rate, unverified success, and when observation data is available, add steps and median time spent;
     * Each skill learned was used several times ([skillUse]); Finally, the threshold conclusion.
     */
    fun compare(
        baseline: List<TaskScore>,
        treated: List<TaskScore>,
        skillUse: Map<String, Int>,
        baselineObserved: List<Observed> = emptyList(),
        treatedObserved: List<Observed> = emptyList(),
    ): String {
        val sb = StringBuilder()
        sb.appendLine("## Baseline vs. Skill-Based")
        sb.appendLine()
        sb.appendLine("| \u6307\u6807 | \u57fa\u7ebf | \u5e26\u6280\u80fd | \u53d8\u5316 |")
        sb.appendLine("|---|---|---|---|")
        fun row(name: String, f: (List<TaskScore>) -> Int) {
            val b = f(baseline); val t = f(treated)
            sb.appendLine("| $name | $b/${baseline.size} | $t/${treated.size} | ${signed(t - b)} |")
        }
        row("Completed") { s -> s.count { it.passed } }
        row("Fake success") { s -> s.count { it.falseSuccess } }
        row("Success not verified") { s -> s.count { it.unverified } }
        if (baselineObserved.isNotEmpty() && treatedObserved.isNotEmpty()) {
            fun med(o: List<Observed>, f: (Observed) -> Double) = median(o.map(f))
            val bs = med(baselineObserved) { it.steps.toDouble() }; val ts = med(treatedObserved) { it.steps.toDouble() }
            sb.appendLine("| \u6b65\u6570\u4e2d\u4f4d\u6570 | ${num(bs)} | ${num(ts)} | ${signedNum(ts - bs)} |")
            val bt = med(baselineObserved) { it.wallMs / 1000.0 }; val tt = med(treatedObserved) { it.wallMs / 1000.0 }
            sb.appendLine("| \u8017\u65f6\u4e2d\u4f4d\u6570(\u79d2) | ${num(bt)} | ${num(tt)} | ${signedNum(tt - bt)} |")
            // Quantities are matched by question number: only questions that have been completed in both rounds are compared, and the median of each question is taken (if the number of questions in the two rounds differs, the total cannot be compared).
            val bById = baseline.map { it.id }.zip(baselineObserved).toMap()
            val pairs = treated.map { it.id }.zip(treatedObserved).mapNotNull { (id, t) -> bById[id]?.let { it to t } }
            if (pairs.isNotEmpty()) {
                fun row(name: String, f: (Observed) -> Double) {
                    val b = median(pairs.map { f(it.first) }); val t = median(pairs.map { f(it.second) })
                    sb.appendLine("| $name(\u914d\u5bf9 ${pairs.size} \u9898\u4e2d\u4f4d\u6570) | ${num(b)} | ${num(t)} | ${signedNum(t - b)} |")
                }
                row("Enter token") { it.inputTokens.toDouble() }
                row("Output token") { it.outputTokens.toDouble() }
                row("Cache hit rate %") { if (it.inputTokens == 0L) 0.0 else Math.round(it.cachedTokens * 1000.0 / it.inputTokens) / 10.0 }
            }
        }
        sb.appendLine()
        sb.appendLine("## The skills learned were used several times")
        sb.appendLine()
        if (skillUse.isEmpty()) sb.appendLine("No skills learned were used.")
        else skillUse.entries.sortedByDescending { it.value }.forEach { (name, n) -> sb.appendLine("- $name:$n times") }
        sb.appendLine()
        val g = gate(baseline, treated)
        sb.appendLine("## Threshold")
        sb.appendLine()
        sb.appendLine(if (g.passed) "Pass: No fake success in one round with skills, completion count must not be less than baseline minus 1." else "Not passing:")
        g.reasons.forEach { sb.appendLine("- $it") }
        return sb.toString()
    }

    private fun signed(d: Int) = if (d > 0) "+$d" else "$d"
    private fun signedNum(d: Double) = if (d > 0) "+${num(d)}" else num(d)

    internal fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    /** Nearest rank method: the ceil(0.9n) after sorting. */
    internal fun p90(xs: List<Double>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        return s[ceil(0.9 * s.size).toInt() - 1]
    }

    private fun ratio(a: Int, b: Int): String =
        if (b == 0) "$a/0(—)" else "$a/$b(${String.format(Locale.ROOT, "%.1f", a * 100.0 / b)}%)"

    private fun percent(a: Long, b: Long): String =
        if (b == 0L) "—" else String.format(Locale.ROOT, "%.1f%%", a * 100.0 / b)

    private fun num(x: Double): String =
        if (x == Math.floor(x) && !x.isInfinite()) x.toLong().toString()
        else String.format(Locale.ROOT, "%.2f", x).trimEnd('0').trimEnd('.')
}
