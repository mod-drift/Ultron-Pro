package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.safety.verify.AnswerSource
import com.wangzan101.ultronpro.core.safety.verify.AnswerSources
import com.wangzan101.ultronpro.core.safety.verify.Criteria
import com.wangzan101.ultronpro.core.safety.verify.Grounding
import com.wangzan101.ultronpro.core.safety.verify.Verdict
import com.wangzan101.ultronpro.core.safety.verify.Verification
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Check the task status before submitting the answer. */
internal data class ReviewFacts(
    /** The tools for this task have been adjusted (the ones that have not been adjusted are chat and common sense, and there is no material to check). */
    val acted: Boolean,
    /** Has done something external or irreversible (has allowed such an action, or handed over payment to the user). */
    val outward: Boolean,
    /** It has not been re-read since the most recent action that changed the status: the answer is that no one has read the result. */
    val unreadChange: Boolean,
)

/**
 * Verification before final answer submission. Come according to risk, no return:
 * - This task has not been checked with a single tool (you can answer it in chat, common sense, and dialogue): not checked, not checked.
 * - Literal check ([Grounding.check]): The numbers, numbers, dates, citations and stated calculations (a operator b = c) in the answer must have the original text in the materials read for this task.
 * If the answer contains such facts and everything is correct, it is considered verified; if the answer does not contain such facts and there is literally nothing to verify, it is considered unverified.
 * - If you have done something external or irreversible, you have not re-read it after the last action to change the state, or if the literal verification does not match, please also check the model ([Verifier]); it will be considered verified only if it passes.
 * When there are unmatched conclusions ([Review.gaps], [Review.objections]), the loop will be returned to the model; if not, these points will be marked as unconfirmed and handed over (see AgentLoop).
 * Sources ([Review.sources]) are also found here by code ([AnswerSources]).
 */
internal class AnswerReview(
    private val tools: ToolDispatcher,
    private val verifier: Verifier?,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
) {
    /** The product path only sorts out the sources and does not initiate another round of verification for the final reply. */
    suspend fun sourcesOnly(goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> =
        AnswerSources.of(tools.evidence(fresh = false).ledger, goal, answer, media)

    /**
     * [gaps] are the places in the answer that cannot be found in the materials I read, and [objections] are the reasons why the verification model was not completed; the two together are [unconfirmed].
     * [reviewed] is false, which means nothing has been verified (nothing can be verified, and no model is requested to be verified); [verified] is true only when it has been verified and everything is correct.
     * [note] is the reason why the verifier failed to verify; [verdict] is the conclusion of the verification model (unless it is null).
     */
    class Review(
        val gaps: List<String> = emptyList(), val objections: List<String> = emptyList(), val sources: List<AnswerSource> = emptyList(),
        val reviewed: Boolean = true, val verified: Boolean = true, val note: String? = null, val verdict: Verdict? = null,
    ) {
        val unconfirmed: List<String> get() = (gaps + objections).distinct()
    }

    /** Check the answer given by the [step] step. [media]: Image number saved at each step; [verifying]: adjust the model when you want to verify it (the interface displays "validation is in progress " ). */
    suspend fun review(
        goal: String, answer: String, step: Int, facts: ReviewFacts, earlierGoals: List<String>, media: Map<Int, List<Int>>, verifying: () -> Unit,
    ): Review {
        if (!facts.acted) return Review(reviewed = false, verified = false)
        val v = verifier
        // The only word check is the book (last read in it) and not reread; the interface at this point is reread only when the model is verified
        val read = tools.evidence(fresh = false)
        val sources = AnswerSources.of(read.ledger, goal, answer, media)
        val g = Grounding.check(goal, answer, read.sources(read.ledger.forAnswer(goal, answer)), read.today)
        val gaps = g.unmatched.map { it.text }.distinct()
        val risky = facts.outward || facts.unreadChange
        emit(RunEvent.AnswerCheck(now(), step, g.claims.size, gaps.map(::detail), risky))
        val literalOk = gaps.isEmpty() && g.claims.isNotEmpty()
        if (!risky && gaps.isEmpty()) return Review(sources = sources, reviewed = literalOk, verified = literalOk)
        if (v == null) return Review(gaps = gaps, sources = sources, reviewed = literalOk || gaps.isNotEmpty(), verified = literalOk)
        verifying()
        val ev = tools.evidence(withImage = v.wantsImage)
        val r = v.verify(goal, Criteria.of(goal, facts.outward), answer, ev, earlierGoals)
        emit(RunEvent.Verifier(now(), r.verdict.wire, RunEvent.clip(Redactor.text(detailOf(r).toString())), step))
        return when (r.verdict) {
            Verdict.Pass -> Review(sources = sources, verdict = r.verdict)
            // The standard is the user's original, and the "standard" that is not met is the original: the reason is clear
            Verdict.Fail -> Review(gaps = gaps, objections = listOf(r.reason).filter(String::isNotBlank), sources = sources, verified = false, verdict = r.verdict)
            Verdict.CannotVerify -> (gaps + r.notFound).distinct().let { missing ->
                Review(gaps = missing, sources = sources, verified = false, note = r.reason, verdict = r.verdict)
            }
        }
    }

    private fun detail(s: String) = RunEvent.clip(Redactor.text(s))

    private fun detailOf(v: Verification) = buildJsonObject {
        put("reason", v.reason)
        v.groundedBy?.let { put("groundedBy", it) }
        if (v.notFound.isNotEmpty()) put("notFound", JsonArray(v.notFound.map(::JsonPrimitive)))
        put("checks", JsonArray(v.checks.map { c ->
            buildJsonObject { put("criterion", c.criterion); put("status", c.status); c.quote?.let { put("quote", it) } }
        }))
    }
}
