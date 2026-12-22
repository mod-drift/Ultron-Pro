package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.safety.guard.Severity
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The alarms are blocked: the guards have reported several "calculated" alarms; each word has been lost several times in every place (App or website). */
internal data class StuckState(val warnings: Int = 0, val typed: Map<String, Int> = emptyMap())

/**
 * The fact that an action (one step, or a substep in the batch) is given to the alarm is contained: the conclusion of the guard (the image remains unchanged after moving, it remains unnew, the page is not changed) and the result is that the person who is in the car is not in the same position to read it again and again
 * The plain text successfully entered this time ([StuckAdvice.typedText], not input or the password box is null), where it was at that time.
 */
internal data class StuckInput(val verdicts: List<GuardVerdict>, val typed: String?, val place: String?, val progressed: Boolean = false)

/**
 * Advice given to the model when stuck (put in the advice field of the tool result): the stuck class reminds you to give up after searching for suggestions for the second time;
 * When I typed the same paragraph again in the same place (repeatedly searching for the same things with different words, and couldn’t see it through the guard window), I said I had already typed it several times.
 * The single step and the sub-steps in the batch are performed in the same set. Pure function.
 */
internal object StuckAdvice {
    private val STUCK_CODES = setOf(GuardCode.NoProgress, GuardCode.NoNewState, GuardCode.ReadLoop)

    /** Returns the subsequent accounting and suggestions to be given (null if not). */
    fun next(s: StuckState, input: StuckInput): Pair<StuckState, String?> {
        val warnings = (if (input.progressed) 0 else s.warnings) + input.verdicts.count { it.severity == Severity.Warn && it.code in STUCK_CODES }
        var typed = if (input.progressed) emptyMap() else s.typed
        // Counting by "Current Place + Text": Searching for the same word in other Apps is not a duplicate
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
     * Text entered successfully (leave the initial blank, empty); not entered, failed, or the port did not say "not password box" explicitly as null:
     * The original text will be included in the prompt, and the tool results will be recorded in the operation record.
     */
    fun typedText(verb: Verb?, args: JsonObject, content: JsonObject?): String? {
        if (verb != Verb.TypeText || content?.get("ok") != JsonPrimitive(true) || content["secret"] != JsonPrimitive(false)) return null
        return (args["text"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}
