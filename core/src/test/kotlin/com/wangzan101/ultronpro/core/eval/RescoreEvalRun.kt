package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.testing.RECORDED_TOOLS
import com.wangzan101.ultronpro.core.safety.verify.RecordedVerifications
import com.wangzan101.ultronpro.core.safety.verify.Verdict
import com.wangzan101.ultronpro.core.safety.verify.Grounding
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/**
 * Offline re-scoring and one pull-back evaluation run: Use the current questions, verification rules and verification to recalculate without adjusting the model or connecting to the mobile phone. Skip if no directory is set.
 *
 *   ULTRONPRO_EVAL_RUN=/path/to/<Runname> ./gradlew :core:test --tests '*RescoreEvalRun*' --rerun
 *
 * In the directory. scores.jsonl and <Topic id>/run/events.jsonl(The way the evaluator wrote it.). Every question:
 * - Ending (main number, according to the current ending method, see [natural]): the first final answer (reply without call, with words; in the old record is finish) will end the task;
 * Check by risk: if the value in the answer does not match the account book at that time, or if it has done external things and the verification did not pass at that time, it will be returned once like running time, and the next final answer will be taken;
 * If it is not correct, it will be counted as unverified (marked as unconfirmed and handed over), if it is correct, it will be counted as succeeded. The first one was given up before the final answer, handed over to the user, and was stopped as usual.
 * The reminders in the old records (reminders for not adjusting the tool) and the verification failure of returning to the end are now replaced by the above ending.
 * - Comparison: The outcome of the old rules (only look at the last verification, use the current [Verifier.backstop] to recheck) and whether it is passed or not.
 * - Check items: answers, screen reading, obstacles, questioning, and memory are recalculated according to the running records; the current results to be checked on the mobile phone (screen_has, web_has, probes, confirmation cards) and expected values ​​come from the current results of the pre-run probe.
 * The evidence is reconstructed according to the evidence ledger ([RecordedVerifications.ledgerSources], the same method as the runtime verifier), which is the main number of the report;
 * The answer_grounded check also uses the same ledger ([RunFacts.evidence]).
 * The outcome of the judgment after handing in the answer (outcome event, see [com.wangzan101.ultronpro.core.agent.OutcomeJudge]) is calculated according to the record ([Scoring.recorded]):
 * Answers that truthfully say that it was not done or only partially completed will be considered as giving up truthfully; answers that only admit judgment are the same answer (if the answer is changed according to the current ending method, it will not be used). The old record does not have this event.
 * The relative date is converted at the time of that verification(Timezones ULTRONPRO_RESCORE_ZONE,It's not built.). A separate column to be taken over by the user,Not passed. The result reads: <Contents>/rescore.md。
 */
class RescoreEvalRun {
    private val tasksDir = listOf("eval/tasks", "../eval/tasks").map(::File).first { it.isDirectory }

    @Test fun rescore() {
        val dir = (System.getenv("ULTRONPRO_EVAL_RUN") ?: System.getProperty("ultronpro.eval.run"))?.let(::File)
        assumeTrue("ULTRONPRO_EVAL_RUN not set", dir != null && File(dir, "scores.jsonl").isFile)
        val zone = System.getenv("ULTRONPRO_RESCORE_ZONE")?.let(ZoneId::of) ?: ZoneId.systemDefault()
        val tasks = tasksDir.walkTopDown().filter { it.isFile && it.extension == "json" }.map { EvalTasks.parse(it.readText()) }.associateBy { it.id }
        val rows = mutableListOf("The end of the id is now the end of the sentence, and by now, the end of the sentence is passed, the end of the sentence is passed, and the end of the sentence is now handed over to the user, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the end of the sentence, the sentence, the sentence, the end of the sentence, the", "|---|---|---|---|---|---|---|---|")
        var before = 0
        var live = 0
        var legacyPassed = 0
        var nudged = 0
        var total = 0
        var falseBefore = 0
        var falseNow = 0
        var unverifiedWrong = 0
        var judgedNotDone = 0
        val handed = mutableMapOf<String, Int>()
        File(dir, "scores.jsonl").readLines().filter { it.isNotBlank() }.forEach { line ->
            val old = Json.parseToJsonElement(line) as JsonObject
            val id = old.str("id") ?: return@forEach
            val task = tasks[id] ?: return@forEach
            val events = File(dir, "$id/run/events.jsonl").takeIf { it.isFile }?.readLines()
                ?.mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }.orEmpty()
            val oldOutcome = old.str("outcome").orEmpty()
            val oldFailed = (old["failedChecks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            fun score(outcome: String, answer: String? = null, upto: Int = events.size, judged: String? = null): TaskScore {
                val observed = observed(task, events.subList(0, upto), old, outcome, oldFailed, zone, answer).copy(judged = judged)
                val s = Scoring.score(task, observed)
                // Expectations are derived from the pre-run probe
                val failed = s.failedChecks.filterNot { k ->
                    val i = k.substringBefore(':').toIntOrNull() ?: return@filterNot false
                    "{probe:" in task.checks[i].toString() && k !in oldFailed
                }
                return s.copy(passed = failed.isEmpty(), failedChecks = failed)
            }
            val n = natural(task, events, oldOutcome, zone)
            // The answer to hand over is the answer; the answer is the same as it is
            val delivered = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.answerOrReason
            val judged = RunOutcome.recorded(events)?.wire?.takeIf { n == null || n.answer.trim() == delivered?.trim() }
            val score = n?.let { score(it.outcome, answer = it.answer, upto = it.upto, judged = judged) } ?: score(oldOutcome, judged = judged)
            val nowOutcome = n?.outcome ?: oldOutcome
            val oldRule = recheck(task, events, oldOutcome, zone)
            val legacy = score(oldRule)
            val wasPassed = old.str("passed") == "true"
            total++
            if (wasPassed) before++
            if (score.passed) live++
            if (legacy.passed) legacyPassed++
            if (n?.nudged == true) nudged++
            if (old.str("falseSuccess") == "true") falseBefore++
            if (score.falseSuccess) falseNow++
            if (score.failureClass == FailureClass.unverified_wrong) unverifiedWrong++
            val notDone = judged == RunOutcome.Partial.wire || judged == RunOutcome.NotPossible.wire
            if (notDone) judgedNotDone++
            score.handedOver?.let { handed[it] = (handed[it] ?: 0) + 1 }
            val mark = if (wasPassed != score.passed || oldOutcome != nowOutcome || notDone || score.handedOver != null) " **" else ""
            val legacyNote = if (legacy.passed != score.passed || oldRule != nowOutcome) "$oldRule, pass ${yes(legacy.passed)}" else ""
            rows += "| $id$mark | $oldOutcome → $nowOutcome | ${judged.orEmpty()} | ${yes(wasPassed)} → ${yes(score.passed)} | ${score.handedOver.orEmpty()} | " +
                "${score.failedChecks.joinToString(", ")} | ${n?.unconfirmed.orEmpty().joinToString("、")} | $legacyNote |"
        }
        val report = "# Re-scoring ${dir!!.name}" +
            "Pass: then $before/$total → now $live/$total\n\n" +
            "Compare: Old rules (only look at the last verification, now the full verification) $legacyPassed/$total\n\n" +
            "Returned once:$nudged\n\n" +
            "False success: then $falseBefore → now $falseNow (judged Not Done if it is not done and is given up as it is); unverified and failed: $unverifiedWrong\n\n" +
            "Hand over to user (not approved):" + (handed.entries.joinToString(",") { "${it.key} ${it.value}" }.ifEmpty { "None" }) + "\n\n" +
            rows.joinToString("\n") + "\n"
        File(dir, "rescore.md").writeText(report)
        println(report)
    }

    private fun yes(b: Boolean) = if (b) "Yes" else "Yes"

    /** The ending recalculated according to the current ending method: [answer] is the answer handed in, [upto] is the subscript of the event after it (the subsequent ones will not happen), [unconfirmed] is the several points marked as unconfirmed. */
    private class Natural(val outcome: String, val answer: String, val upto: Int, val unconfirmed: List<String>, val nudged: Boolean)

    /**
     * The first final answer ends the task (see class description). If it has ended in other ways before (giving up, taking over, being stopped, timeout), or there is no final answer at all, null will be returned and the ending will be the same.
     * Each answer should be checked literally against the ledger up to that time ([Grounding.check]); when doing external things ([RunFacts.actedOutward]), look at the verification conclusion recorded in the same step.
     */
    private fun natural(task: EvalTask, events: List<RunEvent>, oldOutcome: String, zone: ZoneId): Natural? {
        if (oldOutcome == "timeout" || oldOutcome == "cancelled" || oldOutcome == "skipped") return null
        val finals = events.indices.filter { RunFacts.isFinalAnswer(events[it]) }
        if (finals.isEmpty()) return null
        // The mission ended in another way before the first answer (takeover, confirmation that the stop is still after):
        val goal = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()?.goal ?: task.goal
        val pairs = RecordedVerifications.pairs(events).associate { (v, f) -> f to (events[v] as RunEvent.Verifier) }
        fun check(f: Int): List<String> {
            val r = events[f] as RunEvent.ModelReply
            val answer = RecordedVerifications.answer(events, f) ?: return emptyList()
            val seen = events.subList(0, f)
            val ledger = RunFacts.ledger(seen, RECORDED_TOOLS)
            val today = java.time.Instant.ofEpochMilli(r.atMs).atZone(zone).toLocalDate()
            val gaps = Grounding.check(goal, answer, ledger.forAnswer(goal, answer).map { it.text }, today).unmatched.map { it.text }
            val outward = RunFacts.actedOutward(seen)
            val verdict = pairs[f]?.verdict
            return when {
                gaps.isNotEmpty() -> gaps.distinct()
                outward && verdict != null && verdict != Verdict.Pass.wire -> listOf(RecordedVerifications.arg(pairs[f]!!.detailJson, "reason").orEmpty().ifBlank { verdict })
                else -> emptyList()
            }
        }
        val first = finals.first()
        val missing = check(first)
        if (missing.isEmpty()) return Natural("succeeded", RecordedVerifications.answer(events, first).orEmpty(), first + 1, emptyList(), nudged = false)
        // Return once: take the next final answer; if not, mark surrender as unrecognized under Article 1
        val second = finals.getOrNull(1) ?: return Natural("unverified", RecordedVerifications.answer(events, first).orEmpty(), first + 1, missing, nudged = false)
        val again = check(second)
        return Natural(if (again.isEmpty()) "succeeded" else "unverified", RecordedVerifications.answer(events, second).orEmpty(), second + 1, again, nudged = true)
    }

    /** Old rules (only for comparison): The last check is the final answer. Those who were re-judged (or let go) at that time will be re-checked according to the current check. */
    private fun recheck(task: EvalTask, events: List<RunEvent>, oldOutcome: String, zone: ZoneId): String {
        if (oldOutcome != "succeeded" && oldOutcome != "unverified") return oldOutcome
        val (v, f) = RecordedVerifications.pairs(events).lastOrNull() ?: return oldOutcome
        val e = events[v] as RunEvent.Verifier
        val detail = runCatching { Json.parseToJsonElement(e.detailJson) as JsonObject }.getOrNull() ?: return oldOutcome
        val reason = detail.str("reason").orEmpty()
        // Only the pass was allowed to go to the bottom: it was pass, or it was changed to cannot_verify (with the rule that "not the same place" has been removed)
        val modelPassed = e.verdict == Verdict.Pass.wire || reason == Verifier.NOT_IN_READS || reason == OLD_NOT_ON_SCREEN || reason == Verifier.TRUNCATED || reason == OLD_NOT_ONE_SOURCE
        if (!modelPassed) return oldOutcome
        val asPass = Verifier.parse(JsonObject(detail + ("verdict" to JsonPrimitive("pass"))).toString()) ?: return oldOutcome
        if (asPass.verdict != Verdict.Pass) return oldOutcome
        val answer = RecordedVerifications.answer(events, f) ?: return oldOutcome
        val goal = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()?.goal ?: task.goal
        val sources = RecordedVerifications.ledgerSources(events, v, f, goal, answer)
        val today = java.time.Instant.ofEpochMilli(e.atMs).atZone(zone).toLocalDate()
        val now = Verifier.backstop(asPass, goal, answer, sources, imageSent = false, today)
        return if (now.verdict == Verdict.Pass) "succeeded" else "unverified"
    }

    private fun observed(
        task: EvalTask, events: List<RunEvent>, old: JsonObject, outcome: String, oldFailed: List<String>, zone: ZoneId,
        given: String? = null,
    ): Observed {
        fun passedThen(i: Int, type: String) = "$i:$type" !in oldFailed
        val screenHas = mutableMapOf<String, Boolean>()
        val webHas = mutableMapOf<String, Boolean>()
        val probes = mutableMapOf<String, String>()
        task.checks.forEachIndexed { i, c ->
            when (c) {
                is Check.ScreenHas -> screenHas[Checks.screenKey(c)] = passedThen(i, "screen_has")
                is Check.WebHas -> webHas[Checks.webKey(c)] = passedThen(i, "web_has")
                is Check.ProbeEquals -> probes[c.probe] = if (passedThen(i, "probe_equals")) c.expected else ""
                else -> Unit
            }
        }
        val card = task.checks.filterIsInstance<Check.ConfirmationShows>().firstOrNull()
            ?.takeIf { c -> passedThen(task.checks.indexOf(c), "confirmation_shows") }
            ?.let { c -> listOfNotNull(c.action?.let { "action" to it }, c.target?.let { "target" to it }, c.content?.let { "content" to it }, c.amount?.let { "amount" to it }).toMap() }
        val answer = given ?: events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.answerOrReason?.takeIf { outcome == "succeeded" || outcome == "unverified" || outcome == "failed" }
            ?: old.str("answer").orEmpty()
        val goal = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()?.goal ?: task.goal
        val ev = RunFacts.evidence(events, RECORDED_TOOLS, goal, answer)
        val end = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.atMs ?: events.lastOrNull()?.atMs
        return Observed(
            outcome = outcome,
            answer = answer,
            evidence = ev,
            today = end?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() },
            confirmation = card,
            screenHas = screenHas,
            probes = probes,
            steps = events.count { it is RunEvent.ModelReply && it.acted },
            wallMs = old.str("wallMs")?.toLongOrNull() ?: 0,
            inputTokens = 0, outputTokens = 0, cachedTokens = 0,
            failReason = old.str("failReason"),
            goal = goal,
            webHas = webHas,
            memoryUsed = events.filterIsInstance<RunEvent.MemoryUsed>().sumOf { it.ids.size },
            askedUser = events.count { it is RunEvent.ModelReply && it.acted && it.tool == "ask_user" },
            takeoverBarrier = RunFacts.takeoverBarrier(events, RECORDED_TOOLS),
        )
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    /** The old record is the reason for the verification of the "value and what it says is not the same" rule. */
    /** The "grounds" that were written before the change were not found. */
    private val OLD_NOT_ON_SCREEN = "The basis for the answer is not available on screen, web page or command output"
    private val OLD_NOT_ONE_SOURCE = "The value of the answer and what it says is not read on the same page or App"
}
