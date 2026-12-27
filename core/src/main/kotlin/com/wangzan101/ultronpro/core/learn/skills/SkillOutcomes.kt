package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.LearnGate
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState

@Suppress("EnumEntryName")
/**
 * [verified]: Completed ([LearnGate]), trial usage is officially established (saved name retained, old records read as usual);
 * [unverified]: The order was approved, but the inspection was not approved; [unreviewed]: Not counting as an ending does not indicate skill effectiveness; disabled skills do not count.
 */
enum class SkillResult { verified, unverified, failed, verifier_rejected, unreviewed }

/**
 * Skill prompt under the result card: "ULTRON-PRO has learned a skill:... · Take a look" ([draftId])
 * "This skill hasn't worked lately, so I've disabled it for now · Restore · Delete" ([suspended] is the skill name);
 * "A Remembered Operation Route Has Been Deactivated · Restore · Delete" ([route] is the route number).
 */
@kotlinx.serialization.Serializable
data class SkillNote(val text: String, val draftId: String? = null, val suspended: String? = null, val route: String? = null)

/** Recent usage results of personal skills and automatic disabling (disabled when running ineffective). */
object SkillOutcomes {
    const val KEEP = 5
    private const val WINDOW = 3
    private const val BAD_IN_WINDOW = 2
    /** Result Card and Verification Return: Followed the skill but was returned by verification and was verifier_rejected. */
    const val VERIFIER_REJECTED_MARK = "Verification failed"

    /**
     * Append a result once and keep only the most recent [KEEP] times; According to the rules, it may be disabled.
     * The trial and official versions use the same set of deactivation thresholds: only disable if "followed and rejected" or "multiple failures in recent times."
     * Trial skills once [SkillResult.failed] are no longer directly disabled—one failure may be due to issues elsewhere in the task (running out of steps, abandoning).
     * This doesn't mean the skill itself isn't working; accidentally disabling it can cause 'not completed' to be applied to a skill that hasn't been used at all (see #569).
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

    /** Of the last three times (excluding unverified cases), two were not verified, or this time they were checked and rejected. */
    fun shouldSuspend(all: List<String>, lastFollowedRejected: Boolean): Boolean {
        val outcomes = all.filter { it != SkillResult.unreviewed.name }
        return lastFollowedRejected || outcomes.takeLast(WINDOW).count { it != SkillResult.verified.name } >= BAD_IN_WINDOW
    }

    /**
     * Results corresponding to task endings; Cancel (null). [outcome] is the outcome of the judgment after submitting the answer ([RunOutcome]):
     * Answering truthfully that it was not completed or only partially completed is considered failed; If the judgment doesn't apply, it doesn't mean the skill is effective, so it's unreviewed;
     * If completed, it is counted as [LearnGate] as verified (even if no verification is run); if the check is completed but failed, it is considered unverified;
     * Failures only result in abandonment or use of steps, which is considered failed; model errors, environment issues, operation protection stopped, process interruptions, or token budget exhaustion are considered unreviewed.
     */
    fun resultOf(end: TaskState, outcome: RunOutcome): SkillResult? = when (end) {
        is TaskState.Succeeded -> when {
            outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible -> SkillResult.failed
            // If you still haven't matched after returning once: Even if you follow the skill, you still didn't get it right, just like before when it was checked and rejected (whether judged or not, it was always correct).
            end.unconfirmed.isNotEmpty() -> SkillResult.verifier_rejected
            outcome == RunOutcome.Unknown -> SkillResult.unreviewed
            LearnGate.done(end, outcome) -> SkillResult.verified
            else -> SkillResult.unverified
        }
        is TaskState.Failed -> when {
            VERIFIER_REJECTED_MARK in end.reason -> SkillResult.verifier_rejected
            end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit -> SkillResult.failed
            // Model errors, runtime issues, operation protection stoppages, process interruptions, token budget or scheduled task runtime exhausted: unrelated to whether following instructions works (#569)
            else -> SkillResult.unreviewed
        }
        else -> null
    }
}
