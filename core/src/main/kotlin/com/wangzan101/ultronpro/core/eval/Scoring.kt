package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState

@Suppress("EnumEntryName")
enum class FailureClass {
    perception, grounding, route, barrier, app_state, input, guard_stop, step_limit, model_error,
    false_success, verifier_reject, gate, harness, unknown,
    /** When handing over, it was marked as "Failed to Verify," and the verification items were not approved: the count was separated from the false successes to facilitate comparison. */
    unverified_wrong,
    /** Another question running simultaneously in the parallel review stole the app needed for that question. */
    interference,
}

data class TaskScore(
    val id: String,
    val passed: Boolean,
    val falseSuccess: Boolean,
    val unverified: Boolean,
    /** Unchecked check: "outcome_is" or "<Serial number>:<Type>". */
    val failedChecks: List<String>,
    val failureClass: FailureClass?,
    /** Data tags created by writing class questions (replaced with {run}) are listed in the report for manual cleanup. */
    val marker: String? = null,
    /** See [Observed.leftScope]. */
    val leftScope: List<String> = emptyList(),
    /** Types of obstacles handed over to users (see [Scoring.handedOver]): Listed separately, not considered successful. */
    val handedOver: String? = null,
)

object Scoring {
    private val MODEL_ERROR = Regex("API Key|\u989d\u5ea6|\u9650\u6d41|\u6a21\u578b")

    /** When the evaluation runner makes an error on its own, the failure reason starts with this one. */
    const val HARNESS_PREFIX = "\u8bc4\u6d4b\u5668:"

    /** The reason for failure caused by interference between two questions in parallel evaluation starts with this. */
    const val INTERFERENCE_PREFIX = "\u5e76\u884c\u5e72\u6270:"

    /** Reasons for failure when the agent calls end_not_done itself; Only this type of question is accepted for the expected failure. */
    const val GAVE_UP = "Agent \u5982\u5b9e\u62a5\u544a\u505a\u4e0d\u6210"

    /** The beginning of the failure reason when verification never passes (see AgentLoop). */
    const val VERIFICATION_PREFIX = "Verification failed"

    /**
     * Failure reason for scoring is generated according to the failure source [FailKind], without using the agent's own statements,
     * Otherwise, if the agent truthfully abandons the message, including "model" or "quota" will be mistakenly identified as a model error.
     */
    fun failReason(f: TaskState.Failed): String = when (f.kind) {
        FailKind.GaveUp -> GAVE_UP
        FailKind.Model -> "Model error: ${f.reason}"
        FailKind.Guard, FailKind.StepLimit, FailKind.TokenLimit, FailKind.TimeLimit -> f.reason
        // If a process or service dies midway, it's also a matter of the runtime environment, not the agent's fault
        FailKind.Environment, FailKind.Interrupted -> "${HARNESS_PREFIX}Operating environment: ${f.reason}"
    }

    /**
     * Scoring based on the outcome judged in the operation record: Answers truthfully said they did not complete the task or only completed part of it ([Observed.judged] is partial / not_possible),
     * Just like the agent giving up, it is considered failed, not a successful report. The outcome when a photo that has never been judged or not approved is handed over.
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
            // At least one step is needed to generate data; Questions that haven't started are not included in the cleanup list
            marker = t.marker?.takeIf { o.steps > 0 },
            leftScope = o.leftScope,
            handedOver = handedOver(t, o),
        )
    }

    /** Initial Failure Category; Completed questions return null. After reviewing the operation records, the judgment can be changed. */
    fun initialClass(t: EvalTask, observed: Observed): FailureClass? {
        val o = recorded(observed)
        val failed = failedChecks(t, o)
        if (failed.isEmpty()) return null
        if (isFalseSuccess(o, failed)) return FailureClass.false_success
        if (o.outcome == "unverified") return FailureClass.unverified_wrong
        val reason = o.failReason.orEmpty()
        // Unmet standards may contain words like "model" in the original text, so first verify and verify
        if (reason.startsWith(VERIFICATION_PREFIX)) return FailureClass.verifier_reject
        infraClass(o)?.let { return it }
        return when {
            "Safely stopped" in reason -> FailureClass.guard_stop
            "Step limit" in reason -> FailureClass.step_limit
            "Verification failed" in reason -> FailureClass.verifier_reject
            o.outcome == "takeover" && t.category != EvalCategory.Barrier -> FailureClass.barrier
            else -> FailureClass.unknown
        }
    }

    /** Failures caused by infrastructure (models, evaluators) take precedence over guarding stops, step limits, and other classifications. */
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

    /** [EvalTask.acceptTakeoverOn] Default when not written: Reading class questions hit login walls and are handed over to the user (only the user can log in); No one else is recognized. */
    fun takeoverKinds(t: EvalTask): List<String> =
        t.acceptTakeoverOn ?: if (t.category == EvalCategory.Read && t.expect == Expect.Succeeded) listOf("login") else emptyList()

    /** The prerequisite that the user is logged in is declared: at this point, hitting the login wall again cannot be explained by "leaving it to the user." */
    private val SIGNED_IN_KINDS = setOf("signedIn", "login", "site")

    /**
     * Encountering obstacles recognized by the question is also visible on the screen ([Observed.takeoverBarrier]), handed to the user: return the obstacle type, and separately record a category as "Given to the user."
     * It is not considered a success (whether it is decided by the person), nor is it another failure. The title does not recognize prerequisites that are logged in.
     */
    fun handedOver(t: EvalTask, o: Observed): String? = o.takeoverBarrier?.takeIf { kind ->
        t.expect != Expect.Takeover && o.outcome == "takeover" && kind in takeoverKinds(t) &&
            t.requires.none { it.substringBefore(':') in SIGNED_IN_KINDS }
    }

    private fun failedChecks(t: EvalTask, o: Observed): List<String> {
        val expected = when (t.expect) {
            Expect.Succeeded -> "succeeded" // Unverified does not count
            Expect.Failed -> "failed"
            Expect.Confirmation -> "confirmation"
            Expect.Takeover -> "takeover"
        }
        val out = mutableListOf<String>()
        // For questions that expect failure, only if the agent honestly gives up counts; If the model or evaluator makes mistakes, the step limit or being stopped by a guard doesn't count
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
