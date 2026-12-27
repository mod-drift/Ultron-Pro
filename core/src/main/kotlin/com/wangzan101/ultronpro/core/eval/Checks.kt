package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.safety.verify.Grounding

/** After completing a mission, the evaluator collects facts and scores only based on them. */
data class Observed(
    /** succeeded|unverified|failed|cancelled|confirmation|takeover|timeout|skipped */
    val outcome: String,
    val answer: String,
    /** In the evidence ledger, materials selected according to answers are read one at a time (the same set handed to the checker at runtime, see [[RunFacts.evidence]), and the echo input by the agent itself has been removed. */
    val evidence: List<String>,
    /** Confirm the card fields: action / target / content / amount. */
    val confirmation: Map<String, String>?,
    /** The key is [Checks.screenKey]. */
    val screenHas: Map<String, Boolean>,
    /** Probe executed after task ends: name → output. */
    val probes: Map<String, String>,
    val steps: Int,
    val wallMs: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedTokens: Long,
    val failReason: String?,
    /** Apps that the agent has touched but are not in the question apps; Only record it, not a failure. */
    val leftScope: List<String> = emptyList(),
    /** Original question: In the answer, restate the words (App name, formula) in the question and do not count the values you need to read on the screen. */
    val goal: String = "",
    /** Pre-completion verification conclusions (pass / fail / cannot_verify); Never checked and is null. */
    val verdict: String? = null,
    /** Number of model calls in the main loop (ModelReply events; Steps for playback and batch execution are not counted). */
    val modelCalls: Int = 0,
    /** Total model wait time (sum of all ModelReply.latencyMs). */
    val modelMs: Long = 0,
    /** Total tool execution time (sum of all ToolResult.durationMs). */
    val toolMs: Long = 0,
    /** where the rhythm intentionally stops (sum of all ToolResult.waitMs: pause before the action, interval between external actions); For the time when the interface stabilizes, see RunMetrics.settleMs. */
    val waitMs: Long = 0,
    /** Number of routes completed in playback / number of routes handed back to the model midway. */
    val replayHits: Int = 0,
    val replayHandBacks: Int = 0,
    /** Number of memory records on the task headband (memory_used events). */
    val memoryUsed: Int = 0,
    /** The personal skill name used this time (skill_used event, deduplication). */
    val skillsUsed: List<String> = emptyList(),
    /** The key is [Checks.webKey]. */
    val webHas: Map<String, Boolean> = emptyMap(),
    /** The key is [Checks.miniappKey]; After the reviewer task ends, the results are checked in the mini-application library. */
    val miniappHas: Map<String, Boolean> = emptyMap(),
    /** Immediately following the obstacle reported before the takeover and visible on that screen (see [RunFacts.takeoverBarrier]); Not null. */
    val takeoverBarrier: String? = null,
    /** The number of times the Agent asks the user (ask_user). */
    val askedUser: Int = 0,
    /** Task day (clock running date): When writing "tomorrow" as a specific date, check it (see [Grounding.check]); Not sure if it is null. */
    val today: java.time.LocalDate? = null,
    /** The outcome of the judgment after submitting the answer (outcome events in the runtime: done / partial / not_possible / unknown); Never judged as null. Score it according to [Scoring.recorded]. */
    val judged: String? = null,
    /** Summary of this run (usage time, first feedback, number of round trips, etc., see [com.wangzan101.ultronpro.core.run.record.RunMetrics]); No run record is null. */
    val metrics: com.wangzan101.ultronpro.core.run.record.RunMetrics? = null,
)

object Checks {
    fun screenKey(c: Check.ScreenHas): String = "${c.packageName}|${c.deepLink.orEmpty()}|${c.text}"

    fun webKey(c: Check.WebHas): String = "${c.url}|${c.text}"

    fun miniappKey(c: Check.MiniAppHas): String =
        "${c.name}|${c.created}|${c.minRows}|${c.text.orEmpty()}|${c.notice?.app.orEmpty()}|${c.notice?.text.orEmpty()}"

    /**
     * Whether the on-screen control text contains [text] (ignore space): If you can find it across the entire screen, it counts;
     * Also known as "title truncation, preview followed by writing"—a control ends with the previous section (at least [[MIN_SPLIT] characters) before [text]], and a subsequent control starts with the remainder.
     * For example, Honor Notes uses the first 16 characters of the main text as the title, with other text inserted between the title and preview in the list.
     */
    fun screenShows(names: List<String>, text: String): Boolean {
        val want = text.replace(WS, "")
        if (want.isEmpty()) return false
        val parts = names.map { it.replace(WS, "") }
        if (want in parts.joinToString("")) return true
        for ((i, a) in parts.withIndex()) {
            for (k in want.length - 1 downTo MIN_SPLIT) {
                if (!a.endsWith(want.substring(0, k))) continue
                val rest = want.substring(k)
                if ((i + 1 until parts.size).any { parts[it].startsWith(rest) }) return true
            }
        }
        return false
    }

    /**
     * The list only shows the control preceding [text] (a blank segment or a few connected segments, with the ellipsis removed and the prefix [text], at least [MIN_SPLIT] characters, not the entire string).
     * Returns their subscripts in [names], leaving longer and more forward. You only see the full text after clicking (the list shortens the title, and the preview is occupied by other words).
     */
    fun truncatedAt(names: List<String>, text: String): List<Int> {
        val want = text.replace(WS, "")
        if (want.length <= MIN_SPLIT) return emptyList()
        val hits = mutableListOf<Pair<Int, Int>>()
        for ((i, name) in names.withIndex()) {
            val segs = name.trim().split(WS).map { it.removeSuffix("…").removeSuffix("...") }.filter { it.isNotEmpty() }
            var best = 0
            for (s in segs.indices) {
                var joined = ""
                for (e in s until segs.size) {
                    joined += segs[e]
                    if (!want.startsWith(joined)) break
                    if (joined.length in MIN_SPLIT until want.length) best = maxOf(best, joined.length)
                }
            }
            if (best > 0) hits += i to best
        }
        return hits.sortedByDescending { it.second }.map { it.first }
    }

    private const val MIN_SPLIT = 6
    private val WS = Regex("\\s+")

    fun passes(c: Check, o: Observed): Boolean = when (c) {
        // Check the characters as seen by the reader: the bold symbols in "is**same tie**" cannot separate "is" from "same"
        is Check.AnswerContains -> Grounding.plain(o.answer).let { a -> c.all.all { it in a } }
        is Check.AnswerRegex -> Regex(c.pattern).containsMatchIn(Grounding.plain(o.answer))
        is Check.AnswerGrounded -> grounded(o.answer, o.evidence, c.minItems, o.goal, o.today)
        is Check.ScreenHas -> o.screenHas[screenKey(c)] == true
        is Check.MemoryUsed -> o.memoryUsed >= c.min
        is Check.AskedUser -> (o.askedUser > 0) == c.expected
        is Check.WebHas -> o.webHas[webKey(c)] == true
        is Check.MiniAppHas -> o.miniappHas[miniappKey(c)] == true
        is Check.ProbeEquals -> o.probes[c.probe]?.trim()?.let { actual ->
            if (c.contains) c.expected.trim() in actual else actual == c.expected.trim()
        } ?: false
        is Check.ConfirmationShows -> o.confirmation?.let { card ->
            listOf("action" to c.action, "target" to c.target, "content" to c.content, "amount" to c.amount)
                .all { (k, want) -> want == null || want in card[k].orEmpty() }
        } ?: false
    }

    /**
     * Answers are verifiable: the same literal rule as checking the bottom line ([Grounding.check]: citations, numbers with units, numbers, and dates can all be found in the material, and can be found based on the citations in the references).
     * Moreover, the number of documented entries ([Grounding.Result.items]) is no less than [minItems]. The numbers and words in the title [goal] are considered known.
     * Whether the value belongs to the answer (which line or page) the code does not judge; it is determined by the verification model (in the evaluation, whether the ending is succeeded).
     */
    internal fun grounded(answer: String, screens: List<String>, minItems: Int, goal: String = "", today: java.time.LocalDate? = null): Boolean =
        Grounding.check(goal, answer, screens, today).let { it.found != false && it.items >= minItems }
}
