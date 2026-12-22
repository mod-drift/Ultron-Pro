package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.safety.verify.Grounding

/** The facts collected by the evaluator after a task is completed, only look at it when scoring. */
data class Observed(
    /** succeeded|unverified|failed|cancelled|confirmation|takeover|timeout|skipped */
    val outcome: String,
    val answer: String,
    /** The evidence book, which contains the material selected by the answer, read at one point (and the same set of items that were handed over to the checker at the time of running, see [RunFacts.evidence]), has removed the echoes that Agent had entered itself. */
    val evidence: List<String>,
    /** Confirm card fields: action / target / content / amount. */
    val confirmation: Map<String, String>?,
    /** The key is [Checks.screenKey]. */
    val screenHas: Map<String, Boolean>,
    /** Probe executed after the task ends: name → output. */
    val probes: Map<String, String>,
    val steps: Int,
    val wallMs: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedTokens: Long,
    val failReason: String?,
    /** Apps that Agent has touched but are not in the question apps; only recorded, not considered a failure. */
    val leftScope: List<String> = emptyList(),
    /** Original text of the question: Reciting the words in the question (App name, calculation formula) in the answer does not count as the value to be read from the screen. */
    val goal: String = "",
    /** The conclusion of the verification before completion (pass / fail / cannot_verify); if it has not been verified, it is null. */
    val verdict: String? = null,
    /** The number of model calls in the main loop (number of ModelReply events; playback and batch execution steps are not counted). */
    val modelCalls: Int = 0,
    /** The total waiting time of the model (sum of each ModelReply.latencyMs). */
    val modelMs: Long = 0,
    /** Total tool execution time (sum of each ToolResult.durationMs). */
    val toolMs: Long = 0,
    /** It is the part where the rhythm is intentionally stopped (the sum of ToolResult.waitMs: the pause before the action, the interval between external actions); see RunMetrics.settleMs for the time when the interface is stable. */
    val waitMs: Long = 0,
    /** The number of routes completed during playback / the number of routes returned to the model midway. */
    val replayHits: Int = 0,
    val replayHandBacks: Int = 0,
    /** The number of memories at the beginning of the task (memory_used event). */
    val memoryUsed: Int = 0,
    /** The name of the personal skill used this time (skill_used event, deduplication). */
    val skillsUsed: List<String> = emptyList(),
    /** The key is [Checks.webKey]. */
    val webHas: Map<String, Boolean> = emptyMap(),
    /** The key is [Checks.miniappKey]; the result of checking in the mini app library after the evaluator task is completed. */
    val miniappHas: Map<String, Boolean> = emptyMap(),
    /** Barriers reported immediately before a takeover that are visible on that screen (see [RunFacts.takeoverBarrier]); not null. */
    val takeoverBarrier: String? = null,
    /** The number of times Agent asked the user (ask_user). */
    val askedUser: Int = 0,
    /** The day of the mission (date of running clock): the answer is to check tomorrow with it when it is written on a specific date (see [Grounding.check]); it is not known as null. */
    val today: java.time.LocalDate? = null,
    /** The outcome of the judgment after handing in the answer (outcome event in the running record: done / partial / not_possible / unknown); if not judged, it is null. Click it to score, see [Scoring.recorded]. */
    val judged: String? = null,
    /** For the summary of this run (time destination, first feedback, number of round trips, etc., see [com.wangzan101.ultronpro.core.run.record.RunMetrics]); no running record is null. */
    val metrics: com.wangzan101.ultronpro.core.run.record.RunMetrics? = null,
)

object Checks {
    fun screenKey(c: Check.ScreenHas): String = "${c.packageName}|${c.deepLink.orEmpty()}|${c.text}"

    fun webKey(c: Check.WebHas): String = "${c.url}|${c.text}"

    fun miniappKey(c: Check.MiniAppHas): String =
        "${c.name}|${c.created}|${c.minRows}|${c.text.orEmpty()}|${c.notice?.app.orEmpty()}|${c.notice?.text.orEmpty()}"

    /**
     * Is there [text] in the control text on the screen (ignoring the blank space): If you can find it if you connect the entire screen;
     * Also recognize "title cut, preview and write" - a control ends with the first sentence of [text] (at least [MIN_SPLIT]), and a subsequent control begins with the rest.
     * For example, Honor Notes uses the first 16 words of the text as the title, and there are other words sandwiched between the title and the preview in the list.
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
     * Only the control section before [text] is displayed in the list (a paragraph separated by whitespace or several consecutive paragraphs, with the ellipsis at the end removed and the prefix of [text], at least [MIN_SPLIT] words, not the entire string),
     * Return their subscripts in [names], the longer they are left, the earlier they are. You can only see the full text by clicking in (the title is truncated in the list, and the preview is occupied by other words).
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
        // Checking the word with the reader: "It's the thicker symbol in the same ** that separates "yes" from "same"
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
     * The answer is well-documented: the same literal rule as checking the bottom line ([Grounding.check]: citations, numbers with units, numbers, and dates can all be found in the material, and can be located based on the citations in it),
     * And the number of documented items ([Grounding.Result.items]) is no less than [minItems]. The numbers and words in the question [goal] are considered known.
     * Whether the value belongs to the thing mentioned in the answer (which line, which page) is not determined by the code, it is determined by the verification model (see whether the ending succeeded in the evaluation).
     */
    internal fun grounded(answer: String, screens: List<String>, minItems: Int, goal: String = "", today: java.time.LocalDate? = null): Boolean =
        Grounding.check(goal, answer, screens, today).let { it.found != false && it.items >= minItems }
}
