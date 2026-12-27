package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb

/** A reminder is sent to the model in a loop: source tag and body (wrapped by [ContextBuilder.notice] into context). */
internal data class Notice(val source: String, val text: String)

/** Snapshot of turn strategy: which step and maximum number of moves. */
internal data class TurnSnapshot(val step: Int, val maxSteps: Int)

/** The same rule as basic prompts: if the desired result is missing the function, item, or value, it cannot be completed; Only when asked "yes" and the app's search explicitly says no is the answer correct. */
internal val ANSWER_OR_FAILURE: String get() = Feedback["answer_or_failure"]

/** Why forbid further operations and only give one last chance to wrap up? */
internal enum class Closeout { StepLimit, Completed, NoNewData }

/**
 * Turn strategy: Should you remind at the start of each step (self-check midway), remind if the reply is empty (or interrupted by output limit), or if it ends, how to remind if the verification doesn't match,
 * After the steps are used up, what is said in the final round and what tools are given? Pure functions, only looking at what is passed.
 * A reply without a call is itself an answer, so I won't worry about it here; Only empty replies will be reminded, and only once.
 */
internal object TurnPolicy {
    /** Mid-check self-check: remind me once when steps are used in these ratios; after searching thoroughly, give up. Tasks with too few steps are not reminded. */
    private val PROGRESS_CHECKS = listOf(0.5, 0.75)
    private const val PROGRESS_CHECK_MIN_STEPS = 10
    /** After running out of steps, the last round only gives up this tool, and answers are written in words. */
    val FINAL_VERBS = setOf(Verb.EndNotDone)

    /** This step is a reminder added before sending the model; Not null. */
    fun beforeStep(s: TurnSnapshot): Notice? {
        if (s.maxSteps < PROGRESS_CHECK_MIN_STEPS) return null
        val used = s.step - 1
        if (PROGRESS_CHECKS.none { (s.maxSteps * it).toInt() == used }) return null
        return Notice(Feedback["progress_source"],
            Feedback.format("progress_check", "used" to used, "max" to s.maxSteps, "answer_or_failure" to ANSWER_OR_FAILURE))
    }

    /**
     * The reply contains no call or words ([truncated]: the word was truncated by the output limit, not a complete answer). [already] True means this kind of reply has just been reminded once:
     * This time, no reminder is given, returning null, and the mission is over.
     */
    fun afterEmpty(already: Boolean, truncated: Boolean): Notice? =
        if (already) null else Notice(Feedback["nudge_source"], Feedback[if (truncated) "truncated_reply" else "empty_reply"])

    /**
     * Answers are checked and not aligned. Reminder when returning once: [gaps] refers to the few points not found in the material read, [objections] is the reason why the verification model failed to do it. Explain separately.
     */
    fun unconfirmed(gaps: List<String>, objections: List<String> = emptyList()): Notice {
        val findings = listOfNotNull(
            gaps.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_gaps", "items" to it.joinToString("\n") { g -> "- $g" }) },
            objections.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_objection", "reasons" to it.joinToString("\n") { o -> "- $o" }) },
        ).joinToString("\n")
        return Notice(Feedback["unconfirmed_source"], Feedback.format("unconfirmed_nudge", "findings" to findings))
    }

    /** The main text of the response is not in the user's language ([m] is from both language families, see [ReplyLanguage]): Revert once and rewrite the entire paragraph in the user's language. */
    fun language(m: ReplyLanguage.Mismatch): Notice =
        Notice(Feedback["language_source"], Feedback.format("language_nudge", "answer" to m.answer.display, "user" to m.user.display))

    /** The reply body omitted a call to [tool] (see [LeakedToolCall]): it was reverted once, then recalled via the tool interface, or replied with text. */
    fun leakedToolCall(tool: String): Notice =
        Notice(Feedback["leaked_call_source"], Feedback.format("leaked_call_nudge", "tool" to tool))

    /** The user agrees or answers ([what]), but then does nothing and then has to submit an answer: remind them to follow it once, or explain why they didn't do it. */
    fun followUp(what: String): Notice = Notice(Feedback["followup_source"], Feedback.format("followup_nudge", "what" to what))

    /** A reminder before the last round after the steps are used up. */
    fun finalTurn(): Notice = Notice(Feedback["final_source"], Feedback["final_turn"])

    /** Finishing after completion or continuous lack of new data: no longer provide operational tools, but results can still be submitted or partially completed truthfully reported. */
    fun closeout(reason: Closeout, progress: RunProgress.Task? = null): Notice {
        val confirmed = progress?.display?.takeIf { it.isNotBlank() }?.let { "\nLatest confirmed progress: $it" }.orEmpty()
        return when (reason) {
            Closeout.StepLimit -> finalTurn()
            Closeout.Completed -> Notice(Feedback["closeout_source"], Feedback.format("completed_closeout", "progress" to confirmed))
            Closeout.NoNewData -> Notice(Feedback["closeout_source"],
                Feedback.format("no_new_data_closeout", "count" to NewDataTracker.LIMIT, "progress" to confirmed))
        }
    }

    /** The final round of tools for models: only abandonment; After finishing, answer directly in writing. */
    fun finalTools(specs: List<ToolSpec>, verbOf: (String) -> Verb?): List<ToolSpec> = specs.filter { verbOf(it.name) in FINAL_VERBS }
}
