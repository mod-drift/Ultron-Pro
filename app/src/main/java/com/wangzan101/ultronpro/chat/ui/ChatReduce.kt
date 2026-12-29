package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.StopSummary
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.task.TaskGate
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.task.REMINDER_RUN_PREFIX
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import kotlinx.coroutines.flow.map
import com.wangzan101.ultronpro.settings.ui.StatusCopy

/** Fold task status and running events into a Q&A (pure function) on chat cards. */
internal object ChatReduce {
    internal fun TaskState.active() = when (this) {
        TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> false
        else -> true
    }

    internal fun ExchangeStatus.active() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> false
        else -> true
    }

    internal fun ExchangeStatus.needsUser() =
        this is ExchangeStatus.NeedsTakeover || this is ExchangeStatus.NeedsInput || this is ExchangeStatus.Paused ||
            this is ExchangeStatus.NeedsConfirmation

    internal fun reduce(ex: Exchange, s: TaskState, appLabel: (String) -> String = { it }, toolLabel: (String) -> String = { it }): Exchange =
        state(ex, s, appLabel).let {
            it.copy(steps = rows(it, toolLabel, appLabel))
        }

    /**
     * The card you need to take action on a task at the moment (take over, agree once, ask you to finish one task first) is the same type as the Q&A on the chat page;
     * Not these types (including queuing or automatic lock screen resume) are null. Use it to block the main chat question, and the button directly applies to that item.
     */
    internal fun needStatus(s: TaskState, appLabel: (String) -> String): ExchangeStatus? = when (s) {
        is TaskState.WaitingTakeover -> ExchangeStatus.NeedsTakeover(s.reason, s.message, s.item, s.amount, s.address)
        is TaskState.WaitingConfirmation -> ExchangeStatus.NeedsConfirmation(
            ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, appLabel(s.request.app)),
            ConfirmationNotifier.requestKey(s), s.taskWide,
        )
        is TaskState.Held -> if (s.reason == TaskGate.LOCKED || s.reason.queued || s.reason.waitingSeat) null else ExchangeStatus.Paused(s.reason.why, s.reason.resumable)
        else -> null
    }

    internal fun state(ex: Exchange, s: TaskState, appLabel: (String) -> String): Exchange =
        stateOf(ex, s, appLabel).let { if (s is TaskState.Held && s.reason.waitingSeat) it else it.copy(seatHolder = null) }

    private fun stateOf(ex: Exchange, s: TaskState, appLabel: (String) -> String): Exchange = when (s) {
        TaskState.Idle -> ex
        is TaskState.Running -> {
            val goals = (s.progress as? RunProgress.Task)?.goals
            // Adjusting MCP to specify which connector to use first, overriding what the model writes
            val progress = s.mcpConnector?.let(StatusCopy::callingMcp) ?: s.progress?.takeIf { goals == null }?.let(StatusCopy::progress)
            // If you first write 'what are you doing' using the model as needed, you don't need to use the intended invocation again
            val said = (s.narration ?: s.reason)?.takeIf(String::isNotBlank)
            val waiting = progress == null && s.tool == null && said == null
            ex.copy(
                status = ExchangeStatus.Working, waitingForModel = waiting, draft = s.preview,
                line = if (waiting) "" else progress ?: said.orEmpty(),
                notes = if (s.step > 0 && said != null) ex.notes + (s.step to said) else ex.notes,
            )
        }
        // Waiting for the phone seat: still working, that line says who is waiting
        is TaskState.Held -> if (s.reason.waitingSeat) {
            ex.copy(status = ExchangeStatus.Working, waitingForModel = false, draft = null, line = s.reason.why, seatHolder = s.reason.ref)
        } else ex.copy(
            // Prerequisites for such abilities: automatically resume when the screen is locked; Waiting in line to start; Only those who can click continue will be allowed to continue
            status = when {
                s.reason == TaskGate.LOCKED -> ExchangeStatus.WaitingUnlock
                s.reason.queued -> ExchangeStatus.Queued(s.reason.why)
                else -> ExchangeStatus.Paused(s.reason.why, s.reason.resumable)
            },
            waitingForModel = false, draft = null,
        )
        is TaskState.WaitingTakeover ->
            ex.copy(status = ExchangeStatus.NeedsTakeover(s.reason, s.message, s.item, s.amount, s.address), waitingForModel = false, draft = null)
        is TaskState.WaitingInput -> ex.copy(status = ExchangeStatus.NeedsInput(s.prompt, s.options), waitingForModel = false, draft = null)
        is TaskState.WaitingConfirmation -> ex.copy(
            waitingForModel = false,
            draft = null,
            status = ExchangeStatus.NeedsConfirmation(
                ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, appLabel(s.request.app)),
                ConfirmationNotifier.requestKey(s), s.taskWide,
            ),
        )
        // Answers are displayed as is (no longer have the basis paragraph written by the model); The source is provided by the code recorded in the runtime log
        is TaskState.Succeeded -> ex.copy(status = ExchangeStatus.Done(s.answer.trim(), null, s.verified, s.note, s.unconfirmed, s.reviewed),
            waitingForModel = false, draft = null, line = "")
        is TaskState.Failed -> ex.copy(status = ExchangeStatus.Failed(s.reason), waitingForModel = false, draft = null, line = "")
        TaskState.Cancelled -> ex.copy(status = ExchangeStatus.Cancelled(), waitingForModel = false, draft = null, line = "")
    }

    /**
     * Step list: one line for each actual action done. The read class only appears when you know where to read, combining the same reading into a line ("Viewed WeChat chat list");
     * Write the action as "Click · WeChat," in that step, the model writes its words and uses it; If unsuccessful, just say 'no success' and no error code will be displayed.
     * The last line's status follows this question and answer: running, waiting for you, finished.
     */
    /** For the failed step, the small text below read: confiscate according to the rules, explain the reason; the rest say 'unsuccessful.' */
    internal fun failedLabel(a: RunEvent.Activity) = ChatCopy.declinedLabel(a.effect) ?: tr(R.string.step_failed)

    internal fun rows(ex: Exchange, toolLabel: (String) -> String, appLabel: (String) -> String): List<StepRow> {
        val out = mutableListOf<StepRow>()
        val said = mutableSetOf<Int>()
        for (a in ex.activities) {
            val where = a.target?.let { where(it, appLabel) }
            val mcp = a.mcpConnector?.let(StatusCopy::calledMcp)
            if (mcp != null) {
                // Via MCP call, single column single line says connector; Failure also shows which connector it is
                out += StepRow(a.step, mcp, if (a.failed) failedLabel(a) else "", StepState.Ok)
            } else if (a.kind == "observe") {
                // Successfully read but don't know where to read: not listed; Lists those that haven't been pronounced as well
                if (where == null && !a.failed) continue
                val text = if (where == null) toolLabel(a.label)
                    else a.title?.takeIf(String::isNotBlank)?.let { tr(R.string.step_viewed_part, where, it) } ?: tr(R.string.step_viewed, where)
                val subtitle = if (a.failed) failedLabel(a) else ""
                val last = out.lastOrNull()
                if (last?.title != text || last.subtitle != subtitle) out += StepRow(a.step, text, subtitle, StepState.Ok)
            } else {
                val reason = if (said.add(a.step)) ex.notes[a.step].orEmpty() else ""
                val title = listOfNotNull(toolLabel(a.label), where).joinToString(" · ")
                out += StepRow(a.step, title, if (a.failed) failedLabel(a) else "", StepState.Ok, reason)
            }
        }
        if (out.isEmpty()) return out
        val last = when (ex.status) {
            ExchangeStatus.Working -> StepState.Run
            is ExchangeStatus.Done -> StepState.Ok
            is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> StepState.Dim
            else -> StepState.Wait
        }
        out[out.lastIndex] = out.last().copy(state = last)
        return out
    }

    /** Explanation for the activity target: Change the package name to the app name, and leave only the domain name on the webpage (if the webpage fails to open, the target may be the entire URL with query parameters). */
    internal fun where(target: String, appLabel: (String) -> String): String? = when {
        target.isBlank() -> null
        listOf(SITE_PREFIX, "网站 ").any(target::startsWith) ->
            listOf(SITE_PREFIX, "网站 ").first { target.startsWith(it) }.let { target.removePrefix(it) }
        target.startsWith("https://") || target.startsWith("http://") -> runCatching { java.net.URI(target).host }.getOrNull()
        com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE.matches(target) -> appLabel(target)
        else -> target
    }

    internal fun fromTurn(t: Turn): Exchange {
        // The front desk writes a round (if the front desk replies during chats or calls, and reports to them): draw a line for the front desk and draw a card for each assigned task
        if (DeskTurn.isDesk(t)) {
            val status = DeskTurn.failure(t)?.let { ExchangeStatus.Failed(it) } ?: ExchangeStatus.Done(t.outcome, null)
            return Exchange(t.userText, emptyList(), status, live = false, runId = t.runId, deskReply = t.outcome, deskTasks = t.deskTasks,
                callId = t.callId, atMs = t.atMs, miniapps = t.miniapps, photos = t.photos, videos = t.videos, audios = t.audios,
                edited = t.edited, editHistory = t.editHistory, via = t.via)
        }
        val status = when (t.status) {
            "succeeded" -> answerParts(t.outcome).let { (a, e) -> ExchangeStatus.Done(a, e) }
            // The receipt for the fixed reminder has not yet been confirmed, but the main text already has a confirmation reminder. It did not go through answer verification and did not add "done."
            "unverified" -> if (t.runId?.startsWith(REMINDER_RUN_PREFIX) == true) {
                ExchangeStatus.Done(t.outcome, null, verified = false, reviewed = false)
            } else answerParts(t.outcome).let { (a, e) ->
                ExchangeStatus.Done(a, e, verified = false, note = t.note, unconfirmed = t.unconfirmed)
            }
            "cancelled" -> {
                val rawSummary = Conversation.stopSummary(t)
                val summary = rawSummary?.let {
                    StopSummary.localizeCancelledHeader(it, uiLocale().toLanguageTag())
                }
                ExchangeStatus.Cancelled(summary)
            }
            else -> ExchangeStatus.Failed(t.outcome)
        }
        return Exchange(t.userText, emptyList(), status, live = false, runId = t.runId,
            memoryNotes = t.memoryNotes, usedMemory = t.usedMemory, skillNotes = t.skillNotes,
            audios = t.audios,
            photos = t.photos,
            videos = t.videos,
            miniapps = t.miniapps,
            keptPage = t.keptPage, keptPageClosed = t.keptPageClosed, atMs = t.atMs, edited = t.edited, editHistory = t.editHistory,
            steers = t.steers.mapIndexed { i, text ->
                SteerNote("turn-$i", text, SteerState.Joined, t.interruptedReplies.getOrNull(i)?.takeIf(String::isNotEmpty),
                    t.finishedReplies.getOrNull(i)?.takeIf(String::isNotEmpty))
            })
    }

    /** One line at the end of each attachment in the message: "Attachment: /workspace/inbox/<Name>(<Size>)"; [files] is the (path, number of bytes) after being copied into the workspace. */
    internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String =
        AttachmentLines.composeBytes(text, files)

    fun sizeLabel(bytes: Long): String = AttachmentLines.sizeLabel(bytes)
}
