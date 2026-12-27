package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/**
 * Stop rules: When and at what end (abandon, guard calls to stop, model error, no answer, step runs out). Not here after finishing:
 * Replies without tool calls are answers, which are checked and submitted after a loop. Pure functions; The instructions shown to users in the ending are not sent to the model.
 */
internal object StopRules {
    /** After performing an action: if you give up, press it to finish; Otherwise, the guard ([stop], the screen guard or the guard of a device that does not move the screen) stops once called. None of them are null, so keep going. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    /** After the steps are used up, the last round uses up the tool (only given end_not_done): abandon pressing it to end, otherwise the count counts as all moves. */
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = FailureTexts.failed(FailureCode.StepLimit(maxSteps), FailKind.StepLimit)

    /** If the closing request itself fails or the result is still not submitted, the ending is determined according to the reason triggered by the closing and does not falsely report that the steps have been used up. */
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> FailureTexts.failed(FailureCode.CloseoutNoResult, FailKind.Model)
        Closeout.NoNewData -> FailureTexts.failed(FailureCode.NoNewData(NewDataTracker.LIMIT), FailKind.Guard)
    }

    /** After one reminder, the model still replied with empty talk (or was cut off again by the output limit). */
    fun noAnswer() = FailureTexts.failed(FailureCode.NoAnswer, FailKind.Model)

    /** After one back-up, the model's tool call came back in text form (see [LeakedToolCall]): the original tag was not handed over as an answer. */
    fun toolCallAsText() = FailureTexts.failed(FailureCode.ToolCallAsText, FailKind.Model)

    /** Model call failed (retried but still not working, or retries were useless). */
    fun modelFailed(e: Throwable): TaskState.Failed = when (e) {
        is ModelError.ProactiveBudgetExceeded ->
            FailureTexts.failed(FailureCode.of(e), FailKind.TokenLimit)
        is ModelError -> FailureTexts.failed(FailureCode.of(e), FailKind.Model)
        else -> FailureTexts.failed(FailureCode.ModelException(e.message ?: e::class.simpleName.orEmpty()), FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val why = when (v.code) {
            GuardCode.NoProgress -> if (v.evidence["treeBlind"] == JsonPrimitive(true)) GuardWhy.NoProgressUnresponsive else GuardWhy.NoProgress
            GuardCode.SameState, GuardCode.StateCycle, GuardCode.NoNewState -> GuardWhy.Circling
            GuardCode.ReadLoop -> GuardWhy.ReadLoop
            GuardCode.TooManyFailures -> GuardWhy.TooManyFailures
            GuardCode.SandboxLoop -> GuardWhy.SandboxLoop
        }
        return FailureTexts.failed(FailureCode.GuardStop(v.code, why), FailKind.Guard)
    }
}
