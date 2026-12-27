package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.safety.guard.Severity
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Bookkeeping for stuck reminders: The guard has reported several "stuck" alerts; Each paragraph has been successfully typed several times in each place (app or website). */
internal data class StuckState(val warnings: Int = 0, val typed: Map<String, Int> = emptyMap())

/**
 * An action (a single step or a sub-step in a comment) is given to the fact of the stuck reminder: the guard's conclusion (repeated reading when the screen does not change, the new state, or the page remains unchanged).
 * The plaintext entered successfully this time ([StuckAdvice.typedText], not entered or the password box is null), where it was at that time.
 */
internal data class StuckInput(val verdicts: List<GuardVerdict>, val typed: String?, val place: String?, val progressed: Boolean = false)

/**
 * Suggestions given to the model when stuck (put in the advice field in the tool results): Stuck class reminders from the second time onward, after searching all suggestions, they should be honestly abandoned;
 * If you lose the same passage in the same place again (repeatedly searching for the same items with different words, the guard's window can't tell), you say you've lost several times.
 * The single step follows the same set as the sub-steps in the batch. Pure function.
 */
internal object StuckAdvice {
    private val STUCK_CODES = setOf(GuardCode.NoProgress, GuardCode.NoNewState, GuardCode.ReadLoop)

    /** Returns the subsequent accounting and recommendations to be given (not null). */
    fun next(s: StuckState, input: StuckInput): Pair<StuckState, String?> {
        val warnings = (if (input.progressed) 0 else s.warnings) + input.verdicts.count { it.severity == Severity.Warn && it.code in STUCK_CODES }
        var typed = if (input.progressed) emptyMap() else s.typed
        // Count by "Current Location + Text": Searching for the same word in other apps does not count as duplicates
        val again = input.typed?.let { t ->
            val key = "${input.place}\u0000$t"
            val n = (typed[key] ?: 0) + 1
            typed = typed + (key to n)
            if (n >= 2 && input.verdicts.any { it.code in STUCK_CODES })
                Feedback.format("repeated_input_advice", "text" to t, "times" to n, "answer_or_failure" to ANSWER_OR_FAILURE) else null
        }
        val advice = if (warnings >= 2 && input.verdicts.any { it.code in STUCK_CODES })
            Feedback.format("give_up_advice", "answer_or_failure" to ANSWER_OR_FAILURE) else again
        return StuckState(warnings, typed) to advice
    }

    /**
     * Text successfully entered this time (remove the first and last spaces; blanks do not count); If not input, failed, or the port does not explicitly state "not password box", it is null:
     * The prompt will include the original text, and the tool's results will be recorded in the runtime.
     */
    fun typedText(verb: Verb?, args: JsonObject, content: JsonObject?): String? {
        if (verb != Verb.TypeText || content?.get("ok") != JsonPrimitive(true) || content["secret"] != JsonPrimitive(false)) return null
        return (args["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}
