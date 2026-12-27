package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.verify.AnswerSource

/** Numbered in the order of the first round of lists (starting from 1); Only include targets confirmed by model evidence. */
data class GoalChecklist(val items: List<String>, val confirmed: Set<Int>, val stale: Boolean)

/** Without using the model, you can see the progress of several steps completed at once, and the task cards and notifications clearly state what you are doing. */
sealed interface RunProgress {
    /** Following the memorized route, I am currently working on step [step]/[[total]. */
    data class Replay(val step: Int, val total: Int) : RunProgress
    /** Execute the [steps] step (do_steps) given by the model at once. */
    data class Batch(val steps: Int) : RunProgress
    /** The number of tasks reported by the main model with work/boundary progress; [name] and [boundary] are written according to the user's language. */
    data class Task(val name: String, val done: Int?, val total: Int?, val boundary: String?, val goals: GoalChecklist? = null) : RunProgress {
        val display: String get() = listOfNotNull(
            name.ifBlank { null },
            done?.let { d -> total?.let { "$d/$it" } ?: d.toString() },
            boundary?.ifBlank { null },
        ).joinToString(" · ")
    }
    /**
     * Another task is using [app] (the name on the interface); pause this step and wait for it to release (the model is ready when the app opens, etc.).
     * It's just waiting for other tasks, and the user doesn't need to do anything: the interface still counts as work, not "you need to handle it."
     */
    data class WaitingForApp(val app: String) : RunProgress
}

sealed interface TaskState {
    /** The final ones are: answered, failed, canceled. */
    sealed interface Terminal : TaskState
    /** It hasn't started running yet. */
    data object Idle : TaskState
    /**
     * [note] is the model's most recent sentence; if there is no sentence, it is the name of the most recently called tool.
     * [tool] is the tool to be called at this step; Null means this step is still waiting for model response (at this point, [note] is still the previous step).
     * [progress] This step during non-empty time is performed several steps without the model (playback route, batch execution).
     * [reason] is the purpose the model writes to this call (reason in the call parameter); Null when not written.
     * [narration] is the statement the model writes on this call (progress description, not response); On the interface, "What are you doing" is used first, not [reason].
     * [preview] is the visible text that has been leaked from the current model request; it has not yet been confirmed whether this is a final response or tool progress.
     * [mcpConnector] is the external MCP connector currently being called (the name in the configuration); Not empty only during the invocation.
     */
    data class Running(
        val step: Int, val note: String, val tool: String? = null, val progress: RunProgress? = null, val reason: String? = null,
        val narration: String? = null,
        val preview: String? = null,
        val mcpConnector: String? = null,
    ) : TaskState
    /** If a prerequisite for an ability is not met at this moment, it will stop here and wait (see [GateReason]); Resume Running after conditions are met or when the user clicks continue. */
    data class Held(val reason: GateReason) : TaskState
    /** At the time of payment, [item]/[[amount]/[address] are listed separately on the handover card; Use [AgentLoop.resumeAfterTakeover] to return the ending. */
    data class WaitingTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : TaskState
    data class WaitingInput(val prompt: String, val options: List<String>? = null) : TaskState
    /**
     * Waiting for users to agree to pay all at once or to declare the question with tools; Answer with [AgentLoop.answerConfirmation], wait for the answer, cancel, or timeout (press Disagree if timed out).
     * [taskWide] cards often grant "All types allowed in this mission" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]), otherwise you can only agree to this one.
     */
    data class WaitingConfirmation(val request: ConfirmationRequest, val taskWide: Boolean = false) : TaskState
    /**
     * If the model does not have tool calls, the reply is [answer] (shown to the user as-is). There are three results for verification:
     * [reviewed] is false and nothing has been verified (no verifiable values in chat or answers, nor is the model checked). At this point, [verified] is also false, and the interface is not marked;
     * If checked and all matches correctly, [verified] is true; If verification is done but not verified, [verified] is false, and [note] is the reason.
     * [unconfirmed] refers to the parts that still haven't matched after being returned once (the answer is still submitted, but these are marked as unconfirmed).
     * [sources] refers to the few reads the code finds from the evidence ledger to support the answer (the model does not write the basis).
     * Learn things (experience route, personal skills, app knowledge) by looking at the outcome you've already judged, not by checking here. See [LearnGate].
     */
    data class Succeeded(
        val answer: String, val verified: Boolean = true, val note: String? = null,
        val sources: List<AnswerSource> = emptyList(), val unconfirmed: List<String> = emptyList(),
        val reviewed: Boolean = true,
    ) : Terminal {
        /** Checked but couldn't verify (marked as unverified on the interface, review marked as unverified). */
        val doubtful: Boolean get() = reviewed && !verified
    }
    /** [kind] is given by the code that generated the failure, not guessed from the [reason] text. */
    data class Failed(val reason: String, val kind: FailKind, val code: FailureCode? = null) : Terminal
    data object Cancelled : Terminal
}

/**
 * Why stop and wait: Determined by the ability to provide this prerequisite (the core does not know exactly what it is). [code] is the name of the state event in the runtime log,
 * [why] is a description for the user (can be empty). If [resumable] is true, the user can click "Continue"; otherwise, it will automatically resume once the condition is met.
 * [needsYou] When set to true, the user must perform a task on their phone before proceeding (the interface says "you need to handle," not just waiting for conditions).
 * [ref] is the conversation you want to jump to because you click this reason (currently only for waiting for a seat: which conversation is waiting for the phone to use); If not, then don't jump.
 */
data class GateReason(val code: String, val why: String = "", val resumable: Boolean = false, val needsYou: Boolean = false, val ref: String? = null) {
    /** If you haven't started yet, you're in the start queue (when parallels are full, and the same dialogue already has a task): it will start automatically when it's your turn. Clicking 'Continue' won't make it skip the queue. */
    val queued: Boolean get() = code == QUEUED

    /** Already started, waiting for other tasks to finish using your phone (phone seats are full): still counted as working, not queuing, no need for you to handle; Automatically resume when it's your turn. */
    val waitingSeat: Boolean get() = code == WAITING_SEAT

    companion object {
        const val QUEUED = "queued"
        const val WAITING_SEAT = "waiting_seat"

        /** Waiting in line to start; [why] is the sentence shown to users (for example, there are a few tasks ahead of them). */
        fun queued(why: String) = GateReason(QUEUED, why)

        /** Waiting for phone seats; [why] Written about who to wait for, [[ref] is that conversation. */
        fun waitingSeat(why: String, ref: String?) = GateReason(WAITING_SEAT, why, ref = ref)
    }
}

/** Source of mission failure. */
enum class FailKind {
    /** Agent calls end_not_done, truthfully saying it can't be done. */
    GaveUp,
    /** Model calls fail, return exceptions, or stop operations without giving results. */
    Model,
    /** Operation protection triggers and safely stops. */
    Guard,
    StepLimit,
    /** The token budget for each task or service provider is exhausted; No more closing requests. */
    TokenLimit,
    /** The scheduled task has passed the maximum run time set and stopped; It's like running out of budget—it doesn't mean the method works. */
    TimeLimit,
    /** Operating environment is not meeting requirements or errors occur (such as mobile operation assistant, accessibility, missing model, virtual screen disconnection, etc.). */
    Environment,
    /**
     * Accepted, the service or process running its task disappeared midway (stopped by the system, process killed).
     * Scoring is just as bad as an error in the runtime environment, not the agent's fault; Learning something or trying skills is not considered incomplete (only [GaveUp], [StepLimit] count).
     */
    Interrupted,
}

