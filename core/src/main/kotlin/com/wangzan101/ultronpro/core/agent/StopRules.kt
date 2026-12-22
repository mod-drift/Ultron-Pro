package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/**
 * Stopping rules: When will the task end and with what ending (abandonment, guard stopping, model error, no answer given, running out of steps). Don’t be here after it’s done:
 * The reply without tool call is the answer, which will be handed over after being checked by the loop. Pure function; the instructions shown to the user in the ending are not sent to the model.
 */
internal object StopRules {
    /** After an action is executed: if you give up, press it to end; otherwise, stop when the guard ([stop], screen guard or guard of a tool that does not move the screen) calls to stop. None are null, continue to do it. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    /** The tool is adjusted in the last round after the number of steps is used up (only end_not_done is given): give up and press it to end, otherwise the number of steps is used up. */
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = FailureTexts.failed(FailureCode.StepLimit(maxSteps), FailKind.StepLimit)

    /** When the closing request itself fails or the result has not yet been handed over, the ending will be based on the reason that triggered the closing, and the number of steps will not be falsely reported. */
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> FailureTexts.failed(FailureCode.CloseoutNoResult, FailKind.Model)
        Closeout.NoNewData -> FailureTexts.failed(FailureCode.NoNewData(NewDataTracker.LIMIT), FailKind.Guard)
    }

    /** After being reminded once, the model still responded with empty words (or was truncated by the output upper limit). */
    fun noAnswer() = FailureTexts.failed(FailureCode.NoAnswer, FailKind.Model)

    /** Once, the model tool was called back in text (see [LeakedToolCall]): the original mark was not given as an answer. */
    fun toolCallAsText() = FailureTexts.failed(FailureCode.ToolCallAsText, FailKind.Model)

    /** Models fail to be called (not again, not again, not again). */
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
