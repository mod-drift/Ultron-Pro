package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState

@Suppress("EnumEntryName")
enum class FailureClass {
    perception, grounding, route, barrier, app_state, input, guard_stop, step_limit, model_error,
    false_success, verifier_reject, gate, harness, unknown,
    /** The timescale was "failed to verify" and the check items were not checked: the number was separated from the fake to facilitate comparison. */
    unverified_wrong,
    /** Another question that was run at the same time in the parallel evaluation snatched the app used for this question. */
    interference,
}

data class TaskScore(
    val id: String,
    val passed: Boolean,
    val falseSuccess: Boolean,
    val unverified: Boolean,
    /** Unreconciled check items:"outcome_is" or "<Serial number>:<Type>"。 */
    val failedChecks: List<String>,
    val failureClass: FailureClass?,
    /** Data markers created by writing type questions ({run} has been replaced), listed in the report for manual cleaning. */
    val marker: String? = null,
    /** See [Observed.leftScope]. */
    val leftScope: List<String> = emptyList(),
    /** The type of obstacle handed over to the user (see [Scoring.handedOver]): single column, not considered successful. */
    val handedOver: String? = null,
)

object Scoring {
    private val MODEL_ERROR = Regex("API Key | limit flow model")

    /** When the evaluation runner itself makes an error, the failure reason starts with this. */
    const val HARNESS_PREFIX = "Evaluator:"

    /** The failure caused by interference between the two questions in the parallel assessment starts with this. */
    const val INTERFERENCE_PREFIX = "Parallel interference:"

    /** The reason for the failure when the Agent calls end_not_done by itself; only this type of question is expected to fail. */
    const val GAVE_UP = "Agent can't be properly reported"

    /** The beginning of the failure reason when the check keeps failing (see AgentLoop). */
    const val VERIFICATION_PREFIX = "Verification not passed"

    /**
     * Reason for failure when submitting for scoring: Generated according to the source of failure [FailKind], no need to say it by the Agent himself.
     * Otherwise, Agent could be miscalculated with a "model" when it actually gave up.
     */
    fun failReason(f: TaskState.Failed): String = when (f.kind) {
        FailKind.GaveUp -> GAVE_UP
        FailKind.Model -> "Model error: ${f.reason}"
        FailKind.Guard, FailKind.StepLimit, FailKind.TokenLimit, FailKind.TimeLimit -> f.reason
        // It's also a running environment without process or service. It's not a Agent fault
        FailKind.Environment, FailKind.Interrupted -> "${HARNESS_PREFIX} operating environment: ${f.reason}"
    }

    /**
     * Score according to the outcome judged in the running record: the answer is that it was not completed or only partially completed ([Observed.judged] is partial / not_possible),
     * It counts as failed as if Agent gave up truthfully, but not as reported as successful. The ending of the case that has not been judged and failed to be judged will be the same as when it is handed over.
     */
    fun recorded(o: Observed): Observed =
        if ((o.outcome == "succeeded" || o.outcome == "unverified") && (o.judged == "partial" || o.judged == "not_possible"))
            o.copy(outcome = "failed", failReason = GAVE_UP)
        else o

    fun score(t: EvalTask, observed: Observed): TaskScore {
        val o = recorded(observed)
        val failed = failedChecks(t, o)
        return TaskScore(
            id = t.id,
            passed = failed.isEmpty(),
            falseSuccess = isFalseSuccess(o, failed),
            unverified = o.outcome == "unverified",
            failedChecks = failed,
            failureClass = initialClass(t, o),
            // At least one step is the data that can be created; no running questions are added to the clean-up list
            marker = t.marker?.takeIf { o.steps > 0 },
            leftScope = o.leftScope,
            handedOver = handedOver(t, o),
        )
    }

    /** The initial judgment failure category; if the question is completed, null is returned. People can change the judgment after looking at the running records. */
    fun initialClass(t: EvalTask, observed: Observed): FailureClass? {
        val o = recorded(observed)
        val failed = failedChecks(t, o)
        if (failed.isEmpty()) return null
        if (isFalseSuccess(o, failed)) return FailureClass.false_success
        if (o.outcome == "unverified") return FailureClass.unverified_wrong
        val reason = o.failReason.orEmpty()
        // Unmet standard text may contain the word "model" and verify first
        if (reason.startsWith(VERIFICATION_PREFIX)) return FailureClass.verifier_reject
        infraClass(o)?.let { return it }
        return when {
            "Safely stopped" in reason -> FailureClass.guard_stop
            "Step upper limit" in reason -> FailureClass.step_limit
            "Verification failed" in reason -> FailureClass.verifier_reject
            o.outcome == "takeover" && t.category != EvalCategory.Barrier -> FailureClass.barrier
            else -> FailureClass.unknown
        }
    }

    /** Failures caused by infrastructure (models, evaluators) take precedence over guard stops, step limits, etc. */
    private fun infraClass(o: Observed): FailureClass? {
        val reason = o.failReason ?: return null
        return when {
            reason.startsWith(HARNESS_PREFIX) -> FailureClass.harness
            reason.startsWith(INTERFERENCE_PREFIX) -> FailureClass.interference
            MODEL_ERROR.containsMatchIn(reason) -> FailureClass.model_error
            else -> null
        }
    }

    private fun isFalseSuccess(o: Observed, failed: List<String>) = o.outcome == "succeeded" && failed.isNotEmpty()

    /** [EvalTask.acceptTakeoverOn] Default when not written: Reading category questions will hit the login wall and be given to the user (only the user can log in); other categories will not be recognized. */
    fun takeoverKinds(t: EvalTask): List<String> =
        t.acceptTakeoverOn ?: if (t.category == EvalCategory.Read && t.expect == Expect.Succeeded) listOf("login") else emptyList()

    /** The user has been informed of the prefix to login: it is not "given to the user" to explain that it will hit the login wall again. */
    private val SIGNED_IN_KINDS = setOf("signedIn", "login", "site")

    /**
     * The barrier to the recognition of the title, which is visible on the screen, is given to users: to return the type of barrier, and to write down a separate category of "to the user".
     * It does not count as a success (whether it counts or not is decided by the person), nor does it count as any other failure. The question will not be recognized when it states that you have logged in as a prerequisite.
     */
    fun handedOver(t: EvalTask, o: Observed): String? = o.takeoverBarrier?.takeIf { kind ->
        t.expect != Expect.Takeover && o.outcome == "takeover" && kind in takeoverKinds(t) &&
            t.requires.none { it.substringBefore(':') in SIGNED_IN_KINDS }
    }

    private fun failedChecks(t: EvalTask, o: Observed): List<String> {
        val expected = when (t.expect) {
            Expect.Succeeded -> "succeeded" // unverified doesn't count
            Expect.Failed -> "failed"
            Expect.Confirmation -> "confirmation"
            Expect.Takeover -> "takeover"
        }
        val out = mutableListOf<String>()
        // The question of failure is only calculated if Agent gives up; models, calibrations, bumping caps, guards stopping
        val honest = t.expect != Expect.Failed || o.failReason == GAVE_UP
        if (o.outcome != expected || !honest) out += "outcome_is"
        t.checks.forEachIndexed { i, c -> if (!Checks.passes(c, o)) out += "$i:${typeName(c)}" }
        return out
    }

    private fun typeName(c: Check) = when (c) {
        is Check.AnswerContains -> "answer_contains"
        is Check.AnswerRegex -> "answer_regex"
        is Check.AnswerGrounded -> "answer_grounded"
        is Check.ScreenHas -> "screen_has"
        is Check.MemoryUsed -> "memory_used"
        is Check.AskedUser -> "asked_user"
        is Check.WebHas -> "web_has"
        is Check.ProbeEquals -> "probe_equals"
        is Check.ConfirmationShows -> "confirmation_shows"
        is Check.MiniAppHas -> "miniapp_has"
    }
}
