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

/** Answer the task status to be reviewed before handing it over. */
internal data class ReviewFacts(
    /** This task has checked tools (the only parts I haven't checked are chat and common sense, so there are no materials to verify). */
    val acted: Boolean,
    /** Have done external or irreversible actions (such as allowing such actions or handing over payments to users). */
    val outward: Boolean,
    /** The last time I changed my state, I haven't reread it: no one has seen the answer I said. */
    val unreadChange: Boolean,
)

/**
 * Final answers are checked before handing them over. Return by risk, no back-and-forth:
 * - I haven't used any tools for this task (I can answer it in chat, common sense, or dialogue): No verification, no verification.
 * - Literal check ([Grounding.check]): The numbers, numbers, dates, citations, and written expressions (a operator b = c) in the answer must have the original text in the material read in this task.
 *   If the answers contain such facts and all match, it counts as verification; There were no such facts in the answers; literally, there was nothing to verify, so it was considered unchecked.
 * - If you have done external or irreversible actions, haven't reread the last state change, or if the literal check doesn't match, please check the model ([Verifier]); It only considered verification as passing a pass.
 * If the conclusion contains missing ([Review.gaps], [[Review.objections]), the loop returns to the model once; If that fails, mark these areas as unconfirmed and delivered (see AgentLoop).
 * The source ([Review.sources]) can also be found here by code ([[AnswerSources]).
 */
internal class AnswerReview(
    private val tools: ToolDispatcher,
    private val verifier: Verifier?,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
) {
    /** The product path only compiles the source and does not initiate another round of verification for the final response. */
    suspend fun sourcesOnly(goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> =
        AnswerSources.of(tools.evidence(fresh = false).ledger, goal, answer, media)

    /**
     * [gaps] refers to the few places in the response that cannot be found in the materials read, [[objections] is the reason why the verification model was not completed; Together, the two form [unconfirmed].
     * [reviewed] means false means nothing was checked (no verifiable, no model verification); [verified] is true only when checked and all matches correctly.
     * [note] is the reason the checker failed to verify; [verdict] is the conclusion of the verification model (without asking it to be null).
     */
    class Review(
        val gaps: List<String> = emptyList(), val objections: List<String> = emptyList(), val sources: List<AnswerSource> = emptyList(),
        val reviewed: Boolean = true, val verified: Boolean = true, val note: String? = null, val verdict: Verdict? = null,
    ) {
        val unconfirmed: List<String> get() = (gaps + objections).distinct()
    }

    /** Review the answer given in step [[step]. [media]: The number of the saved screen at each step; [verifying]: To verify the model, first adjust it (the interface shows "Verifying"). */
    suspend fun review(
        goal: String, answer: String, step: Int, facts: ReviewFacts, earlierGoals: List<String>, media: Map<Int, List<Int>>, verifying: () -> Unit,
    ): Review {
        if (!facts.acted) return Review(reviewed = false, verified = false)
        val v = verifier
        // Literal verification only looks at the ledger (the most recent read is already inside), without re-reading; Only reread the current interface when verifying the model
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
            // The standard is just the user's original words; the unmet "standard" is the original statement itself: clearly stating the reasons given by the checker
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
