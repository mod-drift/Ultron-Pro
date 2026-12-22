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

/** Convert task status and running events into questions and answers on the chat card (pure function). */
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
     * The card that asks you to do something you are doing now (accept, agree once, ask you to do something first) is the same as the one in the Q&A on the chat page;
     * Not these types (including queuing, lock screen automatic continuation) are null. The main chat question card uses it, and the button acts directly on that one.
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
            // MCP is in the middle of a process
            val progress = s.mcpConnector?.let(StatusCopy::callingMcp) ?: s.progress?.takeIf { goals == null }?.let(StatusCopy::progress)
            // "What are you doing?" Use the model to write. No more calls
            val said = (s.narration ?: s.reason)?.takeIf(String::isNotBlank)
            val waiting = progress == null && s.tool == null && said == null
            ex.copy(
                status = ExchangeStatus.Working, waitingForModel = waiting, draft = s.preview,
                line = if (waiting) "" else progress ?: said.orEmpty(),
                notes = if (s.step > 0 && said != null) ex.notes + (s.step to said) else ex.notes,
            )
        }
        // Wait for cell phone seats: Still working, who's that line waiting for?
        is TaskState.Held -> if (s.reason.waitingSeat) {
            ex.copy(status = ExchangeStatus.Working, waitingForModel = false, draft = null, line = s.reason.why, seatHolder = s.reason.ref)
        } else ex.copy(
            // Preconditions for the capacity: to continue automatically when the screen is locked; to start in line; to continue only if the rest of the points continue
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
        // Answer as shown (no more modeled base section); source given by the code in the operating record
        is TaskState.Succeeded -> ex.copy(status = ExchangeStatus.Done(s.answer.trim(), null, s.verified, s.note, s.unconfirmed, s.reviewed),
            waitingForModel = false, draft = null, line = "")
        is TaskState.Failed -> ex.copy(status = ExchangeStatus.Failed(s.reason), waitingForModel = false, draft = null, line = "")
        TaskState.Cancelled -> ex.copy(status = ExchangeStatus.Cancelled(), waitingForModel = false, draft = null, line = "")
    }

    /**
     * Step list: a line for each item actually done. Read classes only appear when they know where they are read, and read the same line together ( " A chat list of micro-credits " );
     * Action writing "Click .Wind" is done using the words of the model; failure is not successful, it does not show the wrong code.
     * The status of the last line follows this question and answer: running, waiting for you, finished.
     */
    /** The line below the failed step: the reason for the rule of confiscation is that the rest said "not successful". */
    internal fun failedLabel(a: RunEvent.Activity) = ChatCopy.declinedLabel(a.effect) ?: tr(R.string.step_failed)

    internal fun rows(ex: Exchange, toolLabel: (String) -> String, appLabel: (String) -> String): List<StepRow> {
        val out = mutableListOf<StepRow>()
        val said = mutableSetOf<Int>()
        for (a in ex.activities) {
            val where = a.target?.let { where(it, appLabel) }
            val mcp = a.mcpConnector?.let(StatusCopy::calledMcp)
            if (mcp != null) {
                // A single line saying connector via MCP; failure also shows which connector
                out += StepRow(a.step, mcp, if (a.failed) failedLabel(a) else "", StepState.Ok)
            } else if (a.kind == "observe") {
                // It works without knowing where it is: no, no, no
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

    /** The way the active object is viewed by others: the package name is replaced with the App name, and only the domain name is left on the web page (when the web page fails to be opened, the object may be the entire URL with query parameters). */
    internal fun where(target: String, appLabel: (String) -> String): String? = when {
        target.isBlank() -> null
        target.startsWith(SITE_PREFIX) -> target.removePrefix(SITE_PREFIX)
        target.startsWith("https://") || target.startsWith("http://") -> runCatching { java.net.URI(target).host }.getOrNull()
        com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE.matches(target) -> appLabel(target)
        else -> target
    }

    internal fun fromTurn(t: Turn): Exchange {
        // The front desk's writing round (talking, talking back to the front desk, and reporting on it): drawing a line to the front desk, drawing a card for each assignment
        if (DeskTurn.isDesk(t)) {
            val status = DeskTurn.failure(t)?.let { ExchangeStatus.Failed(it) } ?: ExchangeStatus.Done(t.outcome, null)
            return Exchange(t.userText, emptyList(), status, live = false, runId = t.runId, deskReply = t.outcome, deskTasks = t.deskTasks,
                callId = t.callId, atMs = t.atMs, miniapps = t.miniapps, photos = t.photos, videos = t.videos, audios = t.audios,
                edited = t.edited, editHistory = t.editHistory, via = t.via)
        }
        val status = when (t.status) {
            "succeeded" -> answerParts(t.outcome).let { (a, e) -> ExchangeStatus.Done(a, e) }
            // The reply to the fixed reminder has not yet been confirmed, and the text is still pending. It has not been verified and is not "completed".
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

    /** End message, every Annex I line:"Annex:/workspace/inbox/<Name>(<Size>)」;[files] It's after copying into the workspace. (Path, Bytes)。 */
    internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String =
        AttachmentLines.composeBytes(text, files)

    fun sizeLabel(bytes: Long): String = AttachmentLines.sizeLabel(bytes)
}
