package com.wangzan101.ultronpro.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskNeed
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * A round of tasks without going through the front desk (computer handover, channel delivery, scheduled tasks, capsules, browser page questions, mini apps, ......) The way of drawing in dialogue,
 * Just like what the front desk sent: if you hand it in, it's the bubble on the right (not the source of the line above when typing on this page), and a mission card below ([TaskCard]),
 * The tasks you need to handle are in the card; After completing the harvest, one line ([[TaskDoneRow]), answers, reasons for not finishing, and explanations for stopping are recorded in the gray block below ([[TurnReply]).
 * Line key matches [chatItemKeys]: bubble `u`, interjection `m<i>-<id>`, card `s`, the answer being written `d`, the answer `r`.
 */
internal fun LazyListScope.directTurnHead(
    index: Int, ex: Exchange, conversationId: String?, title: String, vm: ChatViewModel, stage: Takeover.Stage,
    reduceMotion: Boolean, highlightKey: String?, openRun: (String) -> Unit,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            Column {
                val runId = ex.recordedRun
                // Only after the run is ready is the initiator written: If you can't read it during the process, read it again after a while, and read it again after it's done
                val active = ex.status.isActive()
                val origin by produceState<String?>(null, runId, active) {
                    val id = runId ?: return@produceState
                    repeat(if (active) ORIGIN_READS else 1) { attempt ->
                        vm.runOrigin(id)?.let { value = it; return@produceState }
                        if (attempt < ORIGIN_READS - 1) kotlinx.coroutines.delay(ORIGIN_RETRY_MS)
                    }
                }
                UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                    source = sourceLabel(origin)?.let { stringResource(it) })
            }
        }
    }
    ex.steers.filterNot { it.state == com.wangzan101.ultronpro.task.SteerState.Withdrawn }.forEach { n ->
        item("m$index-${n.id}") {
            JumpHighlight(highlightKey == "m$index-${n.id}", reduceMotion) { SteerSupplement(n.text) }
        }
    }
    if (directCardShown(ex)) item("s$index") {
        val detail = ex.recordedRun?.let { id -> { openRun(id) } }
        val phase = directPhase(ex.status)
        if (ex.status.isActive()) DirectTaskCard(ex, "s$index", conversationId, title, phase, vm, stage, reduceMotion, detail)
        else TaskDoneRow(title, phase, "s$index", detail)
    }
}

/** During the process, read the initiator in the run record at most how many times and how long intervals are needed (written only after the start preparation phase, which may take over ten seconds). */
private const val ORIGIN_READS = 60
private const val ORIGIN_RETRY_MS = 1_000L

/** In the title of the card issue, this incident's name had at most this many characters. */
private const val NEED_TITLE_CHARS = 14

/** This round, the line of whether to draw cards or not: Draw all those currently working; Only those that have actually run and have running records are accepted as a line (there is no notification of the round). */
internal fun directCardShown(ex: Exchange): Boolean = ex.status.isActive() || ex.recordedRun != null

/** The initiator (lowercase `RunOrigin` recorded in the operation log) corresponds to the small text in the bubble containing the source; Initiated on mobile phones (capsules, browsers, typing on this page) do not write them. */
internal fun sourceLabel(origin: String?): Int? = when (origin) {
    RunOrigin.Mcp.name.lowercase() -> R.string.chat_source_mcp
    RunOrigin.Channel.name.lowercase() -> R.string.chat_source_channel
    RunOrigin.Trigger.name.lowercase() -> R.string.chat_source_trigger
    else -> null
}

/** Which stage does this round count as on the mission card (same as the front desk matters)? */
internal fun directPhase(status: ExchangeStatus): DeskTaskPhase = when (status) {
    ExchangeStatus.Working -> DeskTaskPhase.Running
    is ExchangeStatus.Queued -> DeskTaskPhase.Queued
    is ExchangeStatus.Done -> DeskTaskPhase.Done
    is ExchangeStatus.Failed -> DeskTaskPhase.Failed
    is ExchangeStatus.Cancelled -> DeskTaskPhase.Cancelled
    ExchangeStatus.WaitingUnlock, is ExchangeStatus.NeedsInput, is ExchangeStatus.NeedsConfirmation,
    is ExchangeStatus.NeedsTakeover, is ExchangeStatus.Paused -> DeskTaskPhase.NeedsYou
}

/**
 * Cards for the current round: Steps are the actual actions done in that round ([deskActionSteps]); When you need to handle it, the card is in the same area as the front-end problem card
 * (Answer, agree once, take over, click continue, unlock). The button applies to the quest in this dialogue.
 */
@Composable
private fun DirectTaskCard(
    ex: Exchange, key: String, conversationId: String?, title: String, phase: DeskTaskPhase, vm: ChatViewModel,
    stage: Takeover.Stage, reduceMotion: Boolean, onDetail: (() -> Unit)?,
) {
    val steps = remember(ex.activities) { deskActionSteps(ex.activities, vm.toolLabels::label, vm.appLabel) }
    val status = ex.status
    val line = when {
        ex.seatHolder != null && ex.line.isNotBlank() -> ex.line
        status is ExchangeStatus.Queued -> deskPhaseStyle(phase).label
        status is ExchangeStatus.NeedsInput -> status.prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        status is ExchangeStatus.NeedsConfirmation -> status.title
        status is ExchangeStatus.NeedsTakeover -> status.message.ifBlank { null }
        status is ExchangeStatus.Paused -> status.why.ifBlank { null }
        status == ExchangeStatus.WaitingUnlock -> stringResource(R.string.chat_wait_unlock)
        else -> null
    } ?: if (phase == DeskTaskPhase.NeedsYou) deskPhaseStyle(phase).label else null
    TaskCard(
        key, "$conversationId/${ex.runId ?: key}", title, phase, line, ex.seatHolder?.let { to -> { vm.openConversation(to) } },
        ex.startedAt.takeIf { it > 0L && phase != DeskTaskPhase.Queued }, steps, reduceMotion,
        onStop = vm::cancel, onDetail = onDetail,
        need = if (phase == DeskTaskPhase.NeedsYou) ({ DirectNeed(status, title, conversationId, stage, vm) }) else null,
    )
}

/** The section in the card you want to handle: the question goes to the front desk ([DeskNeedCard]), and the same button ([NeedStatusCard]) is used to take over, agree, and pause. */
@Composable
private fun DirectNeed(status: ExchangeStatus, fullTitle: String, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel) {
    val ops = NeedOps.of(vm)
    // The name is on the card header; The title of the question section only includes a short name (the names of the following items are full sentences; writing them all would push the question down).
    val title = if (fullTitle.length > NEED_TITLE_CHARS) fullTitle.take(NEED_TITLE_CHARS - 1).trimEnd() + "…" else fullTitle
    when (status) {
        is ExchangeStatus.NeedsInput -> {
            val view = DeskTaskView(
                conversationId.orEmpty(), title, DeskTaskPhase.NeedsYou, null, null,
                need = DeskNeed(status.prompt.trim().ifBlank { null }, status.options?.takeIf { it.isNotEmpty() }),
            )
            DeskNeedCard(view, "need-direct", onAnswer = vm::answer, onCancel = vm::cancel, vm = vm)
        }
        ExchangeStatus.WaitingUnlock -> NeedCard(stringResource(R.string.chat_wait_unlock), stringResource(R.string.chat_unlock_body))
        is ExchangeStatus.NeedsTakeover -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_takeover, title))
        is ExchangeStatus.NeedsConfirmation -> NeedStatusCard(status, stage, ops)
        is ExchangeStatus.Paused -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_handle, title))
        else -> Unit
    }
}

/** Name on the card: The first item in this dialogue uses the dialogue title (if ready), and the rest of the item uses the first line of its own sentence. */
internal fun directTitle(exchanges: List<Exchange>, index: Int, conversationTitle: String?): String {
    val ex = exchanges[index]
    val first = exchanges.indexOfFirst { it.deskReply == null && it.goal.isNotBlank() }
    return (if (index == first) conversationTitle?.takeIf { it.isNotBlank() } else null) ?: ChatCopy.plainTitle(ex.goal)
}
