package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.verify.AnswerSource

/** Numbered in the order of the first round list (starting from 1); only includes targets that the model has confirmed with evidence. */
data class GoalChecklist(val items: List<String>, val confirmed: Set<Int>, val stale: Boolean)

/** The progress of completing several steps at once without going through the model. Task cards and notifications indicate what is being done accordingly. */
sealed interface RunProgress {
    /** Follow the memorized route, currently doing step [step]/[total]. */
    data class Replay(val step: Int, val total: Int) : RunProgress
    /** Execute [steps] steps (do_steps) given by the model at a time. */
    data class Batch(val steps: Int) : RunProgress
    /** The number of tasks/boundary progress reported by the main model with the work; [name] and [boundary] have been written in the user language. */
    data class Task(val name: String, val done: Int?, val total: Int?, val boundary: String?, val goals: GoalChecklist? = null) : RunProgress {
        val display: String get() = listOfNotNull(
            name.ifBlank { null },
            done?.let { d -> total?.let { "$d/$it" } ?: d.toString() },
            boundary?.ifBlank { null },
        ).joinToString(" · ")
    }
    /**
     * Another task is using [app] (name on the interface), stop this step and wait for it to release (the model will be requested when the App is opened, etc.).
     * Just waiting for another assignment, not for the user: the interface is working, not "you."
     */
    data class WaitingForApp(val app: String) : RunProgress
}

sealed interface TaskState {
    /** Several types of endings: answered, failed, canceled. */
    sealed interface Terminal : TaskState
    /** It has not started running yet. */
    data object Idle : TaskState
    /**
     * [note] is the most recent sentence of the model. If there is no word, it is the name of the most recently called tool.
     * [tool] is the tool to be called in this step; if it is empty, it means that this step is still waiting for the model to reply (at this time [note] is still from the previous step).
     * When [progress] is not empty, this step will be performed in several consecutive steps (playback route, batch execution) without going through the model.
     * [reason] is the intention written by the model for this call (the reason in the call parameter); if not written, it is null.
     * [narration] is the model that follows this call (program, not the answer); it is "what" first on the interface, and it is not used again.
     * [preview] is the visible text of the current model request that has flowed out. It has not yet been confirmed whether it is the final reply or tool progress.
     * [mcpConnector] is the external MCP connector (name in configuration) being called at the moment; it is only non-null while the call is in progress.
     */
    data class Running(
        val step: Int, val note: String, val tool: String? = null, val progress: RunProgress? = null, val reason: String? = null,
        val narration: String? = null,
        val preview: String? = null,
        val mcpConnector: String? = null,
    ) : TaskState
    /** The preconditions of an ability are not met at this moment, stop here and wait (see [GateReason]); Running will resume after the conditions are met or the user clicks continue. */
    data class Held(val reason: GateReason) : TaskState
    /** When paying [item]/[amount]/[address] are listed separately on the takeover card; use [AgentLoop.resumeAfterTakeover] to return the ending. */
    data class WaitingTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : TaskState
    data class WaitingInput(val prompt: String, val options: List<String>? = null) : TaskState
    /**
     * Wait for the user to agree to an operation that costs money or the tool declares to ask; answer with [AgentLoop.answerConfirmation], wait until answer, cancel or timeout (press Disagree when timeout).
     * The [taskWide] card is "all the same in this mission" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]), otherwise it will be accepted only once.
     */
    data class WaitingConfirmation(val request: ConfirmationRequest, val taskWide: Boolean = false) : TaskState
    /**
     * The reply to the model without tool call is [answer] (shown to the user as it is). There are three results for verification:
     * If [reviewed] is false, nothing has been verified (there are no verifiable values in chats and answers, and there is no verification of the model). At this time, [verified] is also false, and the interface is not marked;
     * When it has been verified and everything matches, [verified] is true; when it has been verified but failed to be verified, [verified] is false, and [note] is the reason.
     * [unconfirmed] refers to the items that are still not correct after being returned once (the answer is still handed over, and these items are marked as unconfirmed).
     * [sources] are the reads found by the code from the evidence ledger that support the answer (the model does not write the basis).
     * To learn things (experience routes, personal skills, App knowledge), check the judged endings, do not check here, see [LearnGate].
     */
    data class Succeeded(
        val answer: String, val verified: Boolean = true, val note: String? = null,
        val sources: List<AnswerSource> = emptyList(), val unconfirmed: List<String> = emptyList(),
        val reviewed: Boolean = true,
    ) : Terminal {
        /** Checked but failed to verify (marked on the interface and recorded as unverified in the evaluation). */
        val doubtful: Boolean get() = reviewed && !verified
    }
    /** [kind] is given by the code that generated the failure itself, not guessed from the [reason] text. */
    data class Failed(val reason: String, val kind: FailKind, val code: FailureCode? = null) : Terminal
    data object Cancelled : Terminal
}

/**
 * Why stop and wait: It is determined by the ability to give this precondition (the core does not know what it is specifically). [code] is the name of the state event in the running record,
 * [why] is a user-readable (empty) note, and a user can click "go on" when true is available, otherwise the condition is met.
 * [needsYou] is a true that is used by the user to move on the phone to do it (the interface is "you have to deal with" and not just the condition).
 * [ref] is the conversation you want to jump to if you click on this reason (currently it is only used for waiting for a seat: the conversation you are waiting for is on your mobile phone); if not, it will not jump.
 */
data class GateReason(val code: String, val why: String = "", val resumable: Boolean = false, val needsYou: Boolean = false, val ref: String? = null) {
    /** The first step is to start the process of "continue" and to start the process (in parallel, the dialogue is full and the task is already in place): the turn is to start automatically, and the point "continue" cannot be inserted. */
    val queued: Boolean get() = code == QUEUED

    /** If the mobile phone has been started and is waiting for other tasks (the mobile phone seat is full): it is still counted as working, not queued, and does not require you to handle it; it will automatically continue when it is your turn. */
    val waitingSeat: Boolean get() = code == WAITING_SEAT

    companion object {
        const val QUEUED = "queued"
        const val WAITING_SEAT = "waiting_seat"

        /** Queuing and waiting to start; [why] is the sentence for the user (for example, there are several tasks ahead). */
        fun queued(why: String) = GateReason(QUEUED, why)

        /** Waiting for a mobile phone seat; [why] write who you are waiting for, [ref] is the conversation. */
        fun waitingSeat(why: String, ref: String?) = GateReason(WAITING_SEAT, why, ref = ref)
    }
}

/** Source of task failure. */
enum class FailKind {
    /** Agent calls end_not_done, truthfully it cannot be done. */
    GaveUp,
    /** An error occurred when the model was called, an exception was returned, or the operation was stopped but no result was given. */
    Model,
    /** Operation protection triggers, safe stop. */
    Guard,
    StepLimit,
    /** The token budget of each task or each service provider is exhausted; no closing request will be sent. */
    TokenLimit,
    /** The scheduled task ran beyond the maximum running time in the settings and stopped; just like running out of budget, it does not mean that the method is not working. */
    TimeLimit,
    /** The running environment is not satisfactory or there is an error (mobile phone operation assistant, accessibility, no model, virtual screen disconnection, etc.). */
    Environment,
    /**
     * It has been accepted, and the task service or process that executed it disappeared halfway (stopped by the system, the process was killed).
     * It's not like you're scoring or you're going to run the wrong environment. Agent It's a mistake.;You can't even learn anything, or test your skills.(Only [GaveUp]、[StepLimit] Fine.)。
     */
    Interrupted,
}

