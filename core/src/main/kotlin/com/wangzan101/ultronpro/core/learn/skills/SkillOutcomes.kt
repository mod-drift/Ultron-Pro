package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.LearnGate
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState

@Suppress("EnumEntryName")
/**
 * [verified]: completed ([LearnGate]), the trial will be converted to official accordingly (the saved name will be used, and the old record will still be read);
 * [unverified]: The judgment was completed, but the verification failed; [unreviewed]: It was not judged as the ending, which does not indicate whether the skill is working or not, and does not count when it is deactivated.
 */
enum class SkillResult { verified, unverified, failed, verifier_rejected, unreviewed }

/**
 * The skills tips under the result card: "ULTRON-PRO has learned a skill:... look at it."
 * "This skill has recently been discontinued and restored and deleted."
 * "A memorable course of operation is disabled, restored, deleted."
 */
@kotlinx.serialization.Serializable
data class SkillNote(val text: String, val draftId: String? = null, val suspended: String? = null, val route: String? = null)

/** The recent use results and automatic deactivation of personal skills (deactivation if it does not work during operation). */
object SkillOutcomes {
    const val KEEP = 5
    private const val WINDOW = 3
    private const val BAD_IN_WINDOW = 2
    /** Result card and verification return: Following the skill but being returned by verification, it is judged as verifier_rejected. */
    const val VERIFIER_REJECTED_MARK = "Verification not passed"

    /**
     * Append the results once and keep only the latest [KEEP] times; it may be disabled according to the rules.
     * The same de-service threshold is used on trial and officially: it is only suspended when "returned as verified" or "recently failed" in recent times.
     * Trying a skill once [SkillResult.failed] is no longer directly deactivated - a failure may be a problem elsewhere in the task (running out of steps, giving up),
     * The failure to use the technology means that it is not working, and the failure to use it can also put "unfinished" on skills that have never been run (see #569).
     */
    fun record(s: PersonalSkill, r: SkillResult, followed: Boolean): PersonalSkill {
        val outcomes = (s.outcomes + r.name).takeLast(KEEP)
        val suspend = shouldSuspend(outcomes, followed && r == SkillResult.verifier_rejected)
        return s.copy(
            outcomes = outcomes,
            status = when {
                s.status == SkillStatus.trial && r == SkillResult.verified -> SkillStatus.active
                suspend -> SkillStatus.suspended
                else -> s.status
            },
        )
    }

    /** Two of the last three times (those that have not been verified are not counted) were not verified, or this time they were returned after verification. */
    fun shouldSuspend(all: List<String>, lastFollowedRejected: Boolean): Boolean {
        val outcomes = all.filter { it != SkillResult.unreviewed.name }
        return lastFollowedRejected || outcomes.takeLast(WINDOW).count { it != SkillResult.verified.name } >= BAD_IN_WINDOW
    }

    /**
     * The result corresponding to the task ending; if canceled, it will not be remembered (null). [outcome] is the outcome determined after handing in the answer ([RunOutcome]):
     * If the answer is truthful and it says it was not done or only part of it was done, it will be counted as failed; if it is not judged as successful, it does not mean whether the skill is working or not, it will be considered as unreviewed;
     * Press [LearnGate] if it is completed, it will be counted as verified (even if it is not verified), if it is verified but failed, it will be counted as unverified;
     * Failures are only considered as giving up, running out of steps, model errors, environmental problems, operation protection stops, process interruptions, and running out of Token budget are considered as unreviewed.
     */
    fun resultOf(end: TaskState, outcome: RunOutcome): SkillResult? = when (end) {
        is TaskState.Succeeded -> when {
            outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible -> SkillResult.failed
            // One return and one return is still not correct: it's done with skill and wrong, as it was previously verified
            end.unconfirmed.isNotEmpty() -> SkillResult.verifier_rejected
            outcome == RunOutcome.Unknown -> SkillResult.unreviewed
            LearnGate.done(end, outcome) -> SkillResult.verified
            else -> SkillResult.unverified
        }
        is TaskState.Failed -> when {
            VERIFIER_REJECTED_MARK in end.reason -> SkillResult.verifier_rejected
            end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit -> SkillResult.failed
            // Model error, running environment problem, operation protection stop, process interruption, Token budget or timed task run time run time: not related to failure to act (#569)
            else -> SkillResult.unreviewed
        }
        else -> null
    }
}
