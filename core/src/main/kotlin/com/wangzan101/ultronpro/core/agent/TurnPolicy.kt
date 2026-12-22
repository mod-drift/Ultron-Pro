package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb

/** Loops to send a reminder to the model: source tag and text (packaged into context by [ContextBuilder.notice]). */
internal data class Notice(val source: String, val text: String)

/** Snapshot of the round strategy: the number of steps and the upper limit of the number of steps. */
internal data class TurnSnapshot(val step: Int, val maxSteps: Int)

/** The same rule as the basic tip: the result is not possible without the functionality, entry or value to be used; only when asked "Is there any " is the search by App clearly stated that it was not. */
internal val ANSWER_OR_FAILURE: String get() = Feedback["answer_or_failure"]

/** Why is it forbidden to continue the operation and only give the last chance to finish. */
internal enum class Closeout { StepLimit, Completed, NoNewData }

/**
 * Round strategy: Should we remind you at the beginning of each step (self-check midway), remind or end when the reply is empty (or truncated by the output upper limit), how to remind when the check is not correct,
 * What to say and what tools to give in the last round after the number of steps is used up. Pure functions only look at what is passed in.
 * The reply without the call itself is the answer, so it is ignored here; only the empty reply will be reminded, and only once.
 */
internal object TurnPolicy {
    /** Self-examination midway: be reminded once when these proportions are used in the number of steps, and give up truthfully after searching them all. Tasks with too few steps will not be reminded. */
    private val PROGRESS_CHECKS = listOf(0.5, 0.75)
    private const val PROGRESS_CHECK_MIN_STEPS = 10
    /** In the last round after the number of steps is used up, only this tool is given, and the answer is written in text. */
    val FINAL_VERBS = setOf(Verb.EndNotDone)

    /** The reminder is added before sending it to the model in this step; if not, it is null. */
    fun beforeStep(s: TurnSnapshot): Notice? {
        if (s.maxSteps < PROGRESS_CHECK_MIN_STEPS) return null
        val used = s.step - 1
        if (PROGRESS_CHECKS.none { (s.maxSteps * it).toInt() == used }) return null
        return Notice(Feedback["progress_source"],
            Feedback.format("progress_check", "used" to used, "max" to s.maxSteps, "answer_or_failure" to ANSWER_OR_FAILURE))
    }

    /**
     * There are no calls and no words in the reply ([truncated]: the words are truncated by the output upper limit, not a complete answer). [already] is true to indicate that this reply has just been reminded once:
     * There will be no reminder this time, null will be returned, and the task will end.
     */
    fun afterEmpty(already: Boolean, truncated: Boolean): Notice? =
        if (already) null else Notice(Feedback["nudge_source"], Feedback[if (truncated) "truncated_reply" else "empty_reply"])

    /**
     * The answer to the check was incorrect, and the reminder returned once: [gaps] was the ones that were not found in the material read, and [objections] was the reason the verification model was not completed, so separate.
     */
    fun unconfirmed(gaps: List<String>, objections: List<String> = emptyList()): Notice {
        val findings = listOfNotNull(
            gaps.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_gaps", "items" to it.joinToString("\n") { g -> "- $g" }) },
            objections.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_objection", "reasons" to it.joinToString("\n") { o -> "- $o" }) },
        ).joinToString("\n")
        return Notice(Feedback["unconfirmed_source"], Feedback.format("unconfirmed_nudge", "findings" to findings))
    }

    /** The text of the answer is not the language of the user ([m] is a language of both sides, see [ReplyLanguage]): return it once and the whole paragraph is rewritten as the user's language. */
    fun language(m: ReplyLanguage.Mismatch): Notice =
        Notice(Feedback["language_source"], Feedback.format("language_nudge", "answer" to m.answer.display, "user" to m.user.display))

    /** The call to [tool] is leaked in the reply text (see [LeakedToolCall]): return it once, call it again through the tool interface, or answer with text. */
    fun leakedToolCall(tool: String): Notice =
        Notice(Feedback["leaked_call_source"], Feedback.format("leaked_call_nudge", "tool" to tool))

    /** Users agreed or answered ([what]), but then they did nothing: do it once, or explain why. */
    fun followUp(what: String): Notice = Notice(Feedback["followup_source"], Feedback.format("followup_nudge", "what" to what))

    /** Reminder before the last round after running out of steps. */
    fun finalTurn(): Notice = Notice(Feedback["final_source"], Feedback["final_turn"])

    /** Closing after completion or continuous absence of new data: No operational tools are given, but results can still be handed over or partially completed truthfully reported. */
    fun closeout(reason: Closeout, progress: RunProgress.Task? = null): Notice {
        val confirmed = progress?.display?.takeIf { it.isNotBlank() }?.let { "\nLatest confirmed progress: $it" }.orEmpty()
        return when (reason) {
            Closeout.StepLimit -> finalTurn()
            Closeout.Completed -> Notice(Feedback["closeout_source"], Feedback.format("completed_closeout", "progress" to confirmed))
            Closeout.NoNewData -> Notice(Feedback["closeout_source"],
                Feedback.format("no_new_data_closeout", "count" to NewDataTracker.LIMIT, "progress" to confirmed))
        }
    }

    /** The tools given to the model in the last round: only give up; answer directly with text after finishing. */
    fun finalTools(specs: List<ToolSpec>, verbOf: (String) -> Verb?): List<ToolSpec> = specs.filter { verbOf(it.name) in FINAL_VERBS }
}
