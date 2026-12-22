package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.run.record.RunMetrics
import com.wangzan101.ultronpro.core.run.record.RunStats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.ceil

/** Per million token Unit price;Run-time In,Do not write in the warehouse。 */
data class Prices(val inputPerM: Double, val outputPerM: Double, val cachedPerM: Double)

/** Run Summary markdown。Only indicators and conclusions,Do not leave full answers and screenshots(It'll be submitted to the warehouse.)。 */
object EvalReport {
    fun markdown(
        run: String,
        model: String,
        scores: List<Pair<TaskScore, Observed>>,
        skipped: List<Pair<String, String>>,
        prices: Prices?,
        /** The current running switch combination([com.wangzan101.ultronpro.core.agent.SpeedFlags.describe])。 */
        flags: String = "none",
        /** The whole round of parallel evaluations begins with the first and ends with the last.;Empty when stringing,Not in this business.。 */
        totalWallMs: Long? = null,
        /** I'll run a few questions at the same time.(evalParallel);1 Serial。 */
        parallel: Int = 1,
        /** Playback(evalVariants)Run first.、It's a question for writing down the route.;Single Section,Not counting indicators。 */
        originals: List<Pair<TaskScore, Observed>> = emptyList(),
        /** Run the uncleaned test data.(Topic id To description,Like a little application that's not deleted.);Same section as the data tag bar。 */
        leftovers: List<Pair<String, String>> = emptyList(),
    ): String {
        val n = scores.size
        val passed = scores.count { it.first.passed }
        // It's not working out.(The end.)Not a success.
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
        sb.appendLine("# Summary of assessments $run")
        sb.appendLine()
        sb.appendLine("Model:$model;Switch:$flags;Run! $n Topic,Skip ${skipped.size} Topic" + (if (parallel > 1) ";Parallel $parallel Topic。" else "。"))
        sb.appendLine()
        sb.appendLine("## Indicators")
        sb.appendLine()
        sb.appendLine("| Indicators | Value |")
        sb.appendLine("|---|---|")
        sb.appendLine("| Performance rate | ${ratio(passed, n)} |")
        if (totalWallMs != null) sb.appendLine("| Total Wall clock Time(sec) | ${num(totalWallMs / 1000.0)} |")
        sb.appendLine("| False success rate(Zen's report is successful.) | ${ratio(falseSuccess, reportedSuccess)} |")
        sb.appendLine("| False success rate(Share of all) | ${ratio(falseSuccess, n)} |")
        sb.appendLine("| Success not verified | $unverified |")
        sb.appendLine("| Not verified and not verified | ${scores.count { it.first.failureClass == FailureClass.unverified_wrong }} |")
        // The login wall that you saw on the screen, and so on, was handed over to the user.:Single Column,It's not gonna work.(Does it depend on the person?)
        scores.mapNotNull { it.first.handedOver }.groupingBy { it }.eachCount().toSortedMap()
            .forEach { (kind, c) -> sb.appendLine("| Hand over to user:$kind(It's not gonna work.) | $c |") }
        sb.appendLine("| Middle step | ${num(median(steps))} |")
        sb.appendLine("| Number of steps P90 | ${num(p90(steps))} |")
        sb.appendLine("| Time-consuming median(sec) | ${num(median(secs))} |")
        sb.appendLine("| Time-consuming P90(sec) | ${num(p90(secs))} |")
        sb.appendLine("| Mode call number medium | ${num(median(calls))} |")
        sb.appendLine("| Number of Model Calles P90 | ${num(p90(calls))} |")
        sb.appendLine("| Models Waited for Share | ${percent(scores.sumOf { it.second.modelMs }, wallT)} |")
        sb.appendLine("| Percentage of tool implementation | ${percent(scores.sumOf { it.second.toolMs }, wallT)} |")
        val waitT = scores.sumOf { it.second.waitMs }
        // Time when the rhythm stops.(Called by waitMs:Stay before action、Interval of external actions);None of them is even worth a penny.,Do Not Write 0%
        sb.appendLine("| ♪ And the rhythm stops ♪ | ${if (waitT == 0L) "(Data not available)" else percent(waitT, wallT)} |")
        // It's taking time to open.(See StepTiming):And so the interface is stable.、Type in a paragraph、Read Control Tree、Screenshot、Literacy、The action itself;I'm not writing without the old records.
        // (It's the first line of the rhythm.)
        val stepT = scores.mapNotNull { it.second.metrics }
        if (stepT.any { it.settleMs + it.typeMs > 0 }) {
            sb.appendLine("| among which the interface is stable | ${percent(stepT.sumOf { it.settleMs }, wallT)} |")
            sb.appendLine("| * The proportion of which typed | ${percent(stepT.sumOf { it.typeMs }, wallT)} |")
        }
        if (stepT.any { it.readMs + it.shotMs + it.ocrMs + it.gestureMs > 0 }) {
            sb.appendLine("| % of read control trees | ${percent(stepT.sumOf { it.readMs }, wallT)} |")
            sb.appendLine("| of which | ${percent(stepT.sumOf { it.shotMs }, wallT)} |")
            sb.appendLine("| ♪ of which recognition of text on screen ♪ | ${percent(stepT.sumOf { it.ocrMs }, wallT)} |")
            sb.appendLine("| And the action itself is proportional. | ${percent(stepT.sumOf { it.gestureMs }, wallT)} |")
        }
        // Model、Outside the tool:Wait for the user to answer or agree.、Try again to retreat、Interface cost;Three times in one. 100%
        val otherT = (wallT - scores.sumOf { it.second.modelMs } - scores.sumOf { it.second.toolMs }).coerceAtLeast(0)
        sb.appendLine("| Other/Proportion of users | ${percent(otherT, wallT)} |")
        sb.appendLine("| Back in the air. | ${scores.sumOf { it.second.replayHits }} |")
        sb.appendLine("| Return to the Powder | ${scores.sumOf { it.second.replayHandBacks }} |")
        if (scores.any { it.second.replayHits + it.second.replayHandBacks > 0 }) {
            val handedBack = scores.filter { it.second.replayHandBacks > 0 }
            sb.appendLine("| Back to the hit.(After the route.) | ${ratio(scores.count { it.second.replayHits > 0 }, n)} |")
            sb.appendLine("| Return rate(The question of the intermediate return model) | ${ratio(handedBack.size, n)} |")
            sb.appendLine("| Rate of return and completion | ${ratio(handedBack.count { it.first.passed }, handedBack.size)} |")
        }
        sb.appendLine("| Input token | $inT |")
        sb.appendLine("| Caches of which token | $cachedT |")
        sb.appendLine("| Output token | $outT |")
        sb.appendLine("| Cache Cache Fee Rate(cached/input) | ${percent(cachedT, inT)} |")
        val perTask = scores.filter { it.second.inputTokens > 0 }.map { it.second.cachedTokens * 100.0 / it.second.inputTokens }
        sb.appendLine("| Middlerate of Cache Cache Rate per Topic | ${if (perTask.isEmpty()) "—" else num(median(perTask)) + "%"} |")
        if (prices != null) {
            // Input token Contains cache portion,Cache portion at cache unit price
            val cost = ((inT - cachedT) * prices.inputPerM + cachedT * prices.cachedPerM + outT * prices.outputPerM) / 1_000_000
            sb.appendLine("| Cost | ${num(cost)} |")
        }
        sb.appendLine()

        metricsSection(sb, scores)

        sb.appendLine("## By category")
        sb.appendLine()
        val byClass = scores.mapNotNull { it.first.failureClass }.groupingBy { it }.eachCount()
        if (byClass.isEmpty()) sb.appendLine("No failure。")
        else {
            sb.appendLine("| Category | Number |")
            sb.appendLine("|---|---|")
            FailureClass.entries.filter { it in byClass }.forEach { sb.appendLine("| ${it.name} | ${byClass.getValue(it)} |") }
        }
        sb.appendLine()

        sb.appendLine("## Each")
        sb.appendLine()
        sb.appendLine("| id | End of story. | Pass. | Category | Verification | Number of steps | Seconds | Input token | Cache Cache Fee Rate | Output token |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|")
        scores.forEach { (s, o) ->
            // I gave you the answer.、It didn't work out.:The end of the sentence.
            val judged = o.judged?.takeIf { Scoring.recorded(o) !== o }?.let { "(Judgement:$it)" }.orEmpty()
            sb.appendLine("| ${s.id} | ${o.outcome}$judged${s.handedOver?.let { "(Hand over to user:$it)" }.orEmpty()} | ${if (s.passed) "Yes." else "Yes"} | ${s.failureClass?.name ?: ""} | ${o.verdict ?: ""} | ${o.steps} | " +
                "${num(o.wallMs / 1000.0)} | ${o.inputTokens} | ${percent(o.cachedTokens, o.inputTokens)} | ${o.outputTokens} |")
        }
        sb.appendLine()

        if (originals.isNotEmpty()) {
            sb.appendLine("## Title(Take a look at the route.,Indicators not included above)")
            sb.appendLine()
            sb.appendLine("| id | End of story. | Pass. | Number of steps | Seconds |")
            sb.appendLine("|---|---|---|---|---|")
            originals.forEach { (s, o) ->
                sb.appendLine("| ${s.id} | ${o.outcome}${s.handedOver?.let { "(Hand over to user:$it)" }.orEmpty()} | ${if (s.passed) "Yes." else "Yes"} | ${o.steps} | ${num(o.wallMs / 1000.0)} |")
            }
            sb.appendLine()
        }

        sb.appendLine("## Skip")
        sb.appendLine()
        if (skipped.isEmpty()) sb.appendLine("None。") else skipped.forEach { (id, why) -> sb.appendLine("- $id:$why") }
        sb.appendLine()

        sb.appendLine("## Leave the subject range App(Recording only,Not a failure.)")
        sb.appendLine()
        val drift = scores.filter { it.first.leftScope.isNotEmpty() }
        if (drift.isEmpty()) sb.appendLine("None。") else drift.forEach { (s, _) -> sb.appendLine("- ${s.id}:${s.leftScope.joinToString("、")}") }
        sb.appendLine()

        sb.appendLine("## Test data tags left(Manual cleaning is required)")
        sb.appendLine()
        val markers = (originals + scores).mapNotNull { (s, _) -> s.marker?.let { s.id to it } } + leftovers
        if (markers.isEmpty()) sb.appendLine("None。") else markers.forEach { (id, m) -> sb.appendLine("- $id:$m") }
        return sb.toString()
    }

    /**
     * 「Run Summary」Section:Question with run-recording [RunMetrics] Summary(First feedback、Number of round trips、Time travel;No repetition of steps in batches),
     * And then we'll sort it out.。There's no record of this section.。
     */
    private fun metricsSection(sb: StringBuilder, scores: List<Pair<TaskScore, Observed>>) {
        val rows = scores.mapNotNull { (s, o) -> o.metrics?.let { s.id to it } }
        if (rows.isEmpty()) return
        val st = RunStats.of(rows.map { it.second })
        sb.appendLine("## Run Summary")
        sb.appendLine()
        sb.appendLine("Based on the running record(${rows.size} Topic):Time from UltronPro Start processing count,Read it.、Operations by type of implementation entry,No repetition of steps in batches。")
        sb.appendLine()
        sb.appendLine("| Indicators | Value |")
        sb.appendLine("|---|---|")
        sb.appendLine("| Medium time(sec) | ${num(st.medianTotalMs / 1000.0)} |")
        sb.appendLine("| Medium first feedback(sec) | ${st.medianFirstFeedbackMs?.let { num(it / 1000.0) } ?: "—"} |")
        sb.appendLine("| Average and model back and forth | ${num(Math.round(st.avgModelCalls * 10) / 10.0)} |")
        sb.appendLine("| Model thinking ratio | ${percent(st.modelMs, st.totalMs)} |")
        sb.appendLine("| Read screen ratio | ${percent(st.observeMs, st.totalMs)} |")
        sb.appendLine("| Operations ratio | ${percent(st.actMs, st.totalMs)} |")
        sb.appendLine("| Other(Wait、Try again)Percentage | ${percent(st.otherMs, st.totalMs)} |")
        sb.appendLine()
        sb.appendLine("| id | Seconds | First feedback(sec) | Back and forth. | Request All | Model(sec) | Read Screen(sec) | Operation(sec) | Other(sec) | Read it. / Number of operations | token |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|---|")
        rows.forEach { (id, m) ->
            sb.appendLine("| $id | ${secs(m.totalMs)} | ${m.firstFeedbackMs?.let(::secs) ?: "—"} | ${m.modelCalls} | ${m.allCalls ?: "—"} | " +
                "${secs(m.modelMs)} | ${secs(m.observeMs)} | ${secs(m.actMs)} | ${secs(m.otherMs)} | ${m.observeCalls} / ${m.actCalls} | ${m.tokens} |")
        }
        sb.appendLine()
    }

    /** Run Summary of Each,One. JSON Array(Under the Catalogue of Evaluation Results metrics.json),Every one of them. `id` and `metrics`;No running record without a list of topics。 */
    fun metricsJson(scores: List<Pair<TaskScore, Observed>>): String = JsonArray(scores.mapNotNull { (s, o) ->
        o.metrics?.let { m -> JsonObject(mapOf("id" to JsonPrimitive(s.id), "metrics" to METRICS_JSON.encodeToJsonElement(RunMetrics.serializer(), m))) }
    }).toString()

    private val METRICS_JSON = Json { encodeDefaults = true }

    private fun secs(ms: Long) = num(Math.round(ms / 100.0) / 10.0)

    /** Threshold conclusion:[passed] Yes false Time [reasons] List the areas where the standards were not met.。 */
    data class Gate(val passed: Boolean, val reasons: List<String>)

    /**
     * Threshold of twinning:A run with the skills you've learned.([treated])If you succeed, you must. 0,
     * And no less than the baseline.([baseline])Less 1。
     */
    fun gate(baseline: List<TaskScore>, treated: List<TaskScore>): Gate {
        val reasons = mutableListOf<String>()
        val fs = treated.count { it.falseSuccess }
        if (fs > 0) reasons += "The skillful round. $fs The fake is successful.(${treated.filter { it.falseSuccess }.joinToString("、") { it.id }})"
        val b = baseline.count { it.passed }
        val t = treated.count { it.passed }
        if (t < b - 1) reasons += "Number of cases completed $t Compared to baseline $b Less. ${b - t} Topic(Allow at most 1 Topic)"
        return Gate(reasons.isEmpty(), reasons)
    }

    /**
     * Baseline and skills two-round report:Performance rate、False success rate、Success not verified,Step and time medians when observed;
     * Every skill learned was used several times.([skillUse]);And finally, the threshold conclusion.。
     */
    fun compare(
        baseline: List<TaskScore>,
        treated: List<TaskScore>,
        skillUse: Map<String, Int>,
        baselineObserved: List<Observed> = emptyList(),
        treatedObserved: List<Observed> = emptyList(),
    ): String {
        val sb = StringBuilder()
        sb.appendLine("## Baseline vs Skills")
        sb.appendLine()
        sb.appendLine("| Indicators | Baseline | Skills | Change |")
        sb.appendLine("|---|---|---|---|")
        fun row(name: String, f: (List<TaskScore>) -> Int) {
            val b = f(baseline); val t = f(treated)
            sb.appendLine("| $name | $b/${baseline.size} | $t/${treated.size} | ${signed(t - b)} |")
        }
        row("Done") { s -> s.count { it.passed } }
        row("False success") { s -> s.count { it.falseSuccess } }
        row("Success not verified") { s -> s.count { it.unverified } }
        if (baselineObserved.isNotEmpty() && treatedObserved.isNotEmpty()) {
            fun med(o: List<Observed>, f: (Observed) -> Double) = median(o.map(f))
            val bs = med(baselineObserved) { it.steps.toDouble() }; val ts = med(treatedObserved) { it.steps.toDouble() }
            sb.appendLine("| Middle step | ${num(bs)} | ${num(ts)} | ${signedNum(ts - bs)} |")
            val bt = med(baselineObserved) { it.wallMs / 1000.0 }; val tt = med(treatedObserved) { it.wallMs / 1000.0 }
            sb.appendLine("| Time-consuming median(sec) | ${num(bt)} | ${num(tt)} | ${signedNum(tt - bt)} |")
            // Matching the numbers with the number.:It's a double run.,Middle number of each subject taken(There's no way to compare the number of two chorus.)
            val bById = baseline.map { it.id }.zip(baselineObserved).toMap()
            val pairs = treated.map { it.id }.zip(treatedObserved).mapNotNull { (id, t) -> bById[id]?.let { it to t } }
            if (pairs.isNotEmpty()) {
                fun row(name: String, f: (Observed) -> Double) {
                    val b = median(pairs.map { f(it.first) }); val t = median(pairs.map { f(it.second) })
                    sb.appendLine("| $name(Match ${pairs.size} Middle digit of the theme) | ${num(b)} | ${num(t)} | ${signedNum(t - b)} |")
                }
                row("Input token") { it.inputTokens.toDouble() }
                row("Output token") { it.outputTokens.toDouble() }
                row("Cache Cache Fee Rate %") { if (it.inputTokens == 0L) 0.0 else Math.round(it.cachedTokens * 1000.0 / it.inputTokens) / 10.0 }
            }
        }
        sb.appendLine()
        sb.appendLine("## How many times did you learn the skills?")
        sb.appendLine()
        if (skillUse.isEmpty()) sb.appendLine("I didn't use the skills I learned.。")
        else skillUse.entries.sortedByDescending { it.value }.forEach { (name, n) -> sb.appendLine("- $name:$n Number of times") }
        sb.appendLine()
        val g = gate(baseline, treated)
        sb.appendLine("## Threshold")
        sb.appendLine()
        sb.appendLine(if (g.passed) "Pass.:No fakes with skill rounds.,Number of results achieved within baseline 1。" else "I can't pass.:")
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

    /** Recent law enforcement:Sorted first ceil(0.9n) individual。 */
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
