package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.action.Refusals
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.DeclareResult
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.general.RequestConfirmation
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.HandBack
import com.wangzan101.ultronpro.core.tool.HandBackOutcome
import com.wangzan101.ultronpro.core.tool.Outcome
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.run.Interaction
import com.wangzan101.ultronpro.core.run.LocalInteraction
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Waiting for users: Answer follow-up questions, return to management, answer confirmation. During the waiting period, the waiting state is displayed externally; after waiting, it reverts to [running] (provided by the caller);
 * The user's decision (or timeout, skip) becomes the tool result for this call. The interface uses methods like [answerInput] to submit user responses.
 */
internal class UserExchange(
    private val tools: ToolDispatcher,
    private val confirmations: ConfirmationGate?,
    /** Wait for the user to respond and confirm the time limit; at that time, disagree will be considered; Always wait when null. */
    private val confirmTimeoutMs: Long?,
    private val inputTimeoutMs: Long,
    /** What the user said this time (for citation verification of memory_save); Null when not collected. */
    private val utterances: () -> UserUtterances?,
    private val setState: (TaskState) -> Unit,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
) {
    private var threadId = "local"
    private var provenance = RunProvenance()
    private var interaction: Interaction = LocalInteraction
    @Volatile var activeAsk: Delivery.Ask? = null
        private set
    @Volatile private var takeoverReply: CompletableDeferred<HandBack>? = null
    @Volatile private var inputReply: CompletableDeferred<String>? = null
    @Volatile private var confirmationReply: CompletableDeferred<ConfirmChoice>? = null
    /** Replace the answer with the model (when using the user's screen, switch to an explanation, see [UserScreenTurns.asText]); Default as is. */
    var answerText: suspend (String) -> String = { it }

    fun begin(thread: String, run: RunProvenance, channel: Interaction = LocalInteraction) {
        threadId = thread
        provenance = run
        interaction = channel
        activeAsk = null
    }

    private fun ask(kind: Delivery.Ask.Kind, text: String): Delivery.Ask =
        Delivery.Ask(UUID.randomUUID().toString(), threadId, UUID.randomUUID().toString(), kind, text)

    private suspend fun announce(ask: Delivery.Ask): DeliveryState {
        activeAsk = ask
        return interaction.publish(ask)
    }

    private fun resolve(ask: Delivery.Ask) {
        if (activeAsk?.askId == ask.askId) activeAsk = null
        interaction.resolved(ask.askId)
    }

    private fun matches(id: String?): Boolean = id == null || activeAsk?.askId == id

    fun resumeAfterTakeover(result: HandBack, askId: String? = null): Boolean =
        if (matches(askId)) takeoverReply?.complete(result) ?: false else false

    /** Returns false when waiting for questions (timed out, answered). */
    fun answerInput(text: String, askId: String? = null): Boolean =
        if (matches(askId)) inputReply?.complete(text) ?: false else false

    /** New channel instructions replace old questions: end this wait and prevent old tasks from taking over the conversation indefinitely. */
    fun cancelInput(askId: String): Boolean {
        val ask = activeAsk
        if (ask?.askId != askId || ask.kind != Delivery.Ask.Kind.Input) return false
        val pending = inputReply ?: return false
        pending.cancel()
        return true
    }

    fun answerConfirmation(choice: ConfirmChoice, askId: String? = null): Boolean =
        if (matches(askId)) confirmationReply?.complete(choice) ?: false else false

    /** Mission ended: No more waiting for any answers. */
    fun clear() {
        takeoverReply = null
        inputReply = null
        confirmationReply = null
        activeAsk = null
    }

    /** waiting for users to answer follow-up questions, with a maximum of [inputTimeoutMs]; Timeout returned null. The user's response might be something like a verification code, not remembered. */
    suspend fun awaitAnswer(prompt: String, options: List<String>?): String? {
        if (provenance.attendance == Attendance.Unattended) return null
        val pending = CompletableDeferred<String>().also { inputReply = it }
        val ask = ask(Delivery.Ask.Kind.Input, prompt)
        activeAsk = ask
        setState(TaskState.WaitingInput(prompt, options))
        emit(RunEvent.State(now(), "waiting_input", detail(prompt)))
        return try {
            if (announce(ask) == DeliveryState.Failed) null
            else withTimeoutOrNull(inputTimeoutMs) { pending.await() }
        } finally {
            inputReply = null
            resolve(ask)
        }.also { if (it == null) emit(RunEvent.State(now(), "no_answer", detail(prompt))) else utterances()?.add(UserWords.said(com.wangzan101.ultronpro.core.screen.user.UserScreenMessage.parse(it).words, tools)) }?.let { answerText(it) }
    }

    suspend fun input(o: Outcome.Input, running: TaskState): ToolExecution {
        val answer = awaitAnswer(o.prompt, o.options)
        // Facts provided by users in tasks are also the basis for verification
        answer?.let { tools.noteUserAnswer(o.prompt, it) }
        setState(running)
        return ToolExecution(buildJsonObject {
            if (answer != null) { put("ok", true); put("answer", answer) }
            else { put("ok", false); put("error", "no_answer"); put("message", INPUT_TIMEOUT_MESSAGE); put("recoverable", true); put("counts_as_failure", false) }
        })
    }

    /** Waiting for the user to return it; Returns null when aborted task. Wait times out without delay, avoiding losing the task site when users still need to handle it. */
    suspend fun takeover(o: Outcome.Takeover, running: TaskState): ToolExecution? {
        if (provenance.attendance == Attendance.Unattended || provenance.origin == RunOrigin.Child) return null
        val pending = CompletableDeferred<HandBack>().also { takeoverReply = it }
        val ask = ask(Delivery.Ask.Kind.Takeover, o.message)
        activeAsk = ask
        setState(TaskState.WaitingTakeover(o.reason, o.message, o.item, o.amount, o.address))
        emit(RunEvent.State(now(), "waiting_takeover", detail(o.message)))
        val since = now()
        val back = try {
            if (announce(ask) == DeliveryState.Failed) return null
            pending.await()
        } finally { takeoverReply = null; resolve(ask) } ?: return null
        back.note?.let { utterances()?.add(it) }
        tools.noteTakeover(o.reason, back)
        val outcome = if (back.userFinished && back.outcome == HandBackOutcome.complete) "user_finished" else back.outcome.name
        emit(RunEvent.Takeover(now(), o.reason, outcome, back.durationMs ?: (now() - since), back.inputCount))
        if (back.outcome == HandBackOutcome.aborted) return null
        setState(running)
        return ToolExecution(buildJsonObject {
            put("outcome", back.outcome.name)
            if (back.outcome == HandBackOutcome.complete) {
                put("ok", back.appReturnFailure == null)
                put("durationMs", back.durationMs ?: (now() - since))
                back.inputCount?.let { put("inputCount", it) }
                back.stoppedAt?.let { put("stoppedAt", it) }
                back.url?.let { put("url", it) }
                put("note", HANDBACK_NOTE)
                if (back.userFinished) { put("userFinished", true); put("instruction", USER_FINISHED_PROMPT) }
                back.note?.takeIf { it.isNotBlank() }?.let { put("userNote", it) }
            } else {
                put("ok", false)
                put("reason", if (back.outcome == HandBackOutcome.skipped) "takeover_skipped" else "takeover_timeout")
                put("counts_as_failure", false)
                put("note", NO_HANDBACK_NOTE)
            }
            back.appReturnFailure?.let {
                put("error", TargetAppRestoreFailed.CODE)
                put("message", it)
                put("recoverable", true)
                put("counts_as_failure", false)
            }
        })
    }

    /** If the application matches the front desk, wait for the user's response (if you disagree within the time limit, you can cancel); The tool's results are the user's decision. */
    suspend fun confirm(o: Outcome.Confirm, step: Int, running: TaskState): ToolExecution {
        val g = confirmations ?: return ToolExecution(buildJsonObject {
            put("ok", false); put("error", "unknown_tool"); put("tool", RequestConfirmation.name)
            put("message", Feedback["confirmation_unavailable"]); put("recoverable", true)
        })
        val r = o.request
        fun event(decision: String?) = RunEvent.Confirmation(now(), r.action.name, detail(r.target), detail(r.content), r.amount?.let(::detail), decision)
        fun error(code: String, message: String, recoverable: Boolean) = ToolExecution(buildJsonObject {
            put("ok", false); put("error", code); put("message", message)
            put("recoverable", recoverable); put("counts_as_failure", false)
        })
        when (g.declare(r, o.foregroundApp, o.taskWide)) {
            DeclareResult.Mismatch -> {
                emit(event("mismatch"))
                return ToolExecution(buildJsonObject {
                    put("ok", false); put("error", "confirmation_mismatch")
                    put("message", Feedback.format("confirm_app_mismatch", "app" to r.app, "foreground" to (o.foregroundApp ?: "unknown")))
                    put("recoverable", true)
                })
            }
            DeclareResult.Declined -> {
                emit(event("declined_before"))
                return error("confirmation_declined", CONFIRMATION_DECLINED, recoverable = false)
            }
            DeclareResult.Unsupported -> return error("payment_requires_takeover", Refusals.PAYMENT_TAKEOVER, recoverable = true)
            DeclareResult.Pending -> Unit
        }
        // Payments are only made on the phone, and when someone is present, they agree to: channels, schedules, and MCP-initiated tasks are not asked
        if (o.payment && (provenance.origin != RunOrigin.Ui || provenance.attendance == Attendance.Unattended)) {
            g.decide(ConfirmChoice.Deny, step)
            emit(event("declined_remote"))
            return error("confirmation_declined", CONFIRMATION_DECLINED, recoverable = false)
        }
        // Tool declaration to ask (dial-up, reset clear): ask on your phone; Tasks in the owner's private chat are asked in that private chat; Scheduled task inquiry to the channel bound by the host owner.
        // If you can't ask anyone (scheduled tasks without bound channels, group chat, computer, or subtasks), don't do it; tell the model this step and wait for the owner's approval
        val reachable = provenance.ownerTask &&
            if (provenance.origin == RunOrigin.Ui) provenance.attendance != Attendance.Unattended else interaction.remote
        if (!reachable) {
            g.decide(ConfirmChoice.Deny, step)
            emit(event("unreachable"))
            return ToolExecution(Refusals.unavailable())
        }
        val pending = CompletableDeferred<ConfirmChoice>().also { confirmationReply = it }
        val ask = ask(Delivery.Ask.Kind.Confirm, listOfNotNull(r.target.takeIf { it.isNotBlank() && it !in r.content }, r.content, r.amount)
            .joinToString(" "))
        activeAsk = ask
        setState(TaskState.WaitingConfirmation(r, o.taskWide))
        emit(event(null))
        // If no one answers (not beside the phone), just click 'No' and will never automatically agree
        val timeout = if (provenance.attendance == Attendance.Reachable || interaction.remote) confirmTimeoutMs ?: 15 * 60_000L else confirmTimeoutMs
        val answer = try {
            if (announce(ask) == DeliveryState.Failed) null
            else if (timeout == null) pending.await() else withTimeoutOrNull(timeout) { pending.await() }
        } finally { confirmationReply = null; resolve(ask) }
        val choice = answer ?: ConfirmChoice.Deny
        g.decide(choice, step)
        setState(running)
        emit(event(when {
            answer == null -> "timed_out"
            choice == ConfirmChoice.Task && o.taskWide -> "approved_for_task"
            choice.approved -> "approved"
            else -> "declined"
        }))
        return if (choice.approved) ToolExecution(buildJsonObject { put("ok", true); put("approved", true); put("message", CONFIRMATION_APPROVED) })
        else error("confirmation_declined", CONFIRMATION_DECLINED, recoverable = false)
    }

    private fun detail(s: String) = RunEvent.clip(Redactor.text(s))

    companion object {
        val INPUT_TIMEOUT_MESSAGE: String get() = Feedback["no_answer_message"]
        val HANDBACK_NOTE: String get() = Feedback["handback_note"]
        val NO_HANDBACK_NOTE: String get() = Feedback["no_handback_note"]
        val USER_FINISHED_PROMPT: String get() = Feedback["user_finished_prompt"]
        val CONFIRMATION_DECLINED: String get() = Feedback["confirmation_declined"]
        val CONFIRMATION_APPROVED: String get() = Feedback["confirmation_approved"]
    }
}
