package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupPrompt
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState

/**
 * The line "Set" follows the round: track the run-in number on that round; not the match (no synchronisation in dialogue, or no opening of that one)
 * Running record) returns -1, still hanging at the end. If it does not belong to the current dialogue, is not triggered, or has no rounds to hang up, it returns null and does not display.
 */
internal fun phoneSetupRow(need: PhoneSetupPrompt.Need?, conversationId: String?, exchanges: List<Exchange>): Int? {
    if (need == null || exchanges.isEmpty()) return null
    if (need.conversationId != null && need.conversationId != conversationId) return null
    val match = need.runId?.let { rid -> exchanges.indexOfFirst { it.runId == rid } } ?: -1
    return if (match >= 0) match else -1
}

/**
 * The current UI status generates lines of key in the order in which LazyColumn is in. This is the one used for automatic roll-to-end and "jump to a round of messages"
 * No more counting each one. The conditions correspond to ChatScreen.exchange and its affiliated rows one-to-one; the status row at the end occupies a LazyList item even if there is no visible content for the time being.
 */
internal fun chatItemKeys(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
    desk: DeskCards = DeskCards.None,
): List<String> = buildList {
    if (exchanges.isEmpty() && !hasBlocked && calls.isEmpty()) add("empty")
    exchanges.forEachIndexed { index, ex ->
        calls.before(index).forEach { add(it.key) }
        if (timeMarkAt(exchanges, index, calls) != null) add(timeMarkKey(index))
        // Line of front desk: user bubbles, front desk (and one line when there is no word)
        if (ex.deskReply != null) {
            if (ex.goal.isNotEmpty()) add("u$index")
            add("r$index")
            desk.at(index).forEach { add(deskCardKey(it.taskId)) }
            if (ex.audios.isNotEmpty()) add("au$index")
            if (ex.deskPhotos.isNotEmpty()) add("p$index")
            if (ex.deskVideos.isNotEmpty()) add("vi$index")
            if (ex.miniapps.isNotEmpty()) add("ma$index")
            if (ex.files.isNotEmpty()) add("f$index")
            return@forEachIndexed
        }
        // Rounds without front desk running (see [directTurnHead]): bubbles, little word-plugs, task cards
        if (ex.goal.isNotEmpty()) add("u$index")
        ex.steers.filterNot { it.state == SteerState.Withdrawn }.forEach { note -> add("m$index-${note.id}") }
        if (directCardShown(ex)) add("s$index")
        if (!ex.draft.isNullOrBlank()) add("d$index")
        add("r$index")
        if (KeptRow.of(ex, kept) != null) add("k$index")
        if (ex.audios.isNotEmpty()) add("au$index")
        if (ex.photos.isNotEmpty()) add("p$index")
        if (ex.videos.isNotEmpty()) add("vi$index")
        if (ex.miniapps.isNotEmpty()) add("ma$index")
        if (ex.files.isNotEmpty()) add("f$index")
        if (ex.runId != null && (ex.memoryNotes.isNotEmpty() || ex.skillNotes.isNotEmpty())) add("m$index")
        if (phoneSetupRow == index) add("ps$index")
    }
    calls.tail.forEach { add(it.key) }
    needs.forEach { add(needCardKey(it)) }
    if (phoneSetupRow == -1 && exchanges.isNotEmpty()) add("phone-setup")
    if (hasBlocked) add("blocked")
}

/**
 * How many rows will be generated in LazyColumn by the current UI state. Automatically scrolling to the end must use this current state to calculate the target, and cannot read the previous frame.
 * LazyListLayoutInfo.totalItemsCount: Side effects after sending may be executed before the new row measurement, and the old row count will leave the new round outside the viewport.
 */
internal fun chatItemCount(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
    desk: DeskCards = DeskCards.None,
): Int = chatItemKeys(exchanges, kept, phoneSetupRow, hasBlocked, calls, needs, desk).size

/**
 * The card for each event sent by the front desk is hung under which round: it is hung in the round when it is sent out for the first time ([Exchange.deskCards]), and it is drawn only when it is still on the front desk list ([views]).
 * The same item can only be hung once (the row key cannot be repeated).
 */
internal class DeskCards private constructor(private val byTurn: Map<Int, List<DeskTaskView>>) {
    fun at(turn: Int): List<DeskTaskView> = byTurn[turn].orEmpty()

    /** The numbers of the items with cards. */
    val carded: Set<String> = byTurn.values.flatten().mapTo(HashSet()) { it.taskId }

    companion object {
        val None = DeskCards(emptyMap())

        fun of(exchanges: List<Exchange>, views: List<DeskTaskView>): DeskCards {
            if (views.isEmpty()) return None
            val byId = views.associateBy { it.taskId }
            val seen = HashSet<String>()
            val byTurn = HashMap<Int, List<DeskTaskView>>()
            exchanges.forEachIndexed { i, ex ->
                if (ex.deskReply == null) return@forEachIndexed
                val cards = ex.deskCards.mapNotNull { id -> byId[id]?.takeIf { seen.add(id) } }
                if (cards.isNotEmpty()) byTurn[i] = cards
            }
            return DeskCards(byTurn)
        }
    }
}

/** The task [taskId] dispatched by the front desk is the row key of the card below the round in which it was initiated. */
internal fun deskCardKey(taskId: String) = "dt-$taskId"

/** When the task [taskId] sent by the front desk wants you to handle it, but you cannot find the round that initiated it, the row key of the question card at the end of the conversation. */
internal fun needCardKey(taskId: String) = "need-$taskId"

/** If two adjacent rounds are separated by more than this long, draw a line of time in the middle. */
internal const val TIME_MARK_GAP_MS = 5 * 60_000L

/** The key of the time row above the [index] round. */
internal fun timeMarkKey(index: Int) = "t$index"

/** The time of this round: the time when the recovered rotation was saved, and the time when the newly opened use started this time; none of them are null. */
internal val Exchange.timeMs: Long? get() = atMs ?: startedAt.takeIf { it > 0L }

/**
 * The time in the row above the [index] round: draw it when there is time in the first round, and then draw it after [TIME_MARK_GAP_MS] more than the previous round with time;
 * This round is null when there is a call line immediately before this round (the call line has its own time), or there is no time in this round.
 */
internal fun timeMarkAt(exchanges: List<Exchange>, index: Int, calls: CallMarks): Long? {
    if (calls.before(index).isNotEmpty()) return null
    val at = exchanges.getOrNull(index)?.timeMs ?: return null
    val previous = (index - 1 downTo 0).firstNotNullOfOrNull { exchanges[it].timeMs }
    return at.takeIf { previous == null || at - previous > TIME_MARK_GAP_MS }
}

/** The key of the target message in [chatItemKeys]; returns null when the round or message is no longer there. */
internal fun chatTargetKey(exchanges: List<Exchange>, target: ChatTarget): String? {
    if (target is ChatTarget.Call) return callStartKey(target.callId)
    val runId = (target as? ChatTarget.Status)?.runId
    val turn = if (runId == null) target.turnIndex else exchanges.indexOfFirst { it.runId == runId }
    val ex = exchanges.getOrNull(turn) ?: return null
    return when (target) {
        is ChatTarget.Message -> {
            val note = target.steerIndex?.let { visibleSteer(ex, it) }
            val showSteps = ex.status.isActive() && !(ex.status == ExchangeStatus.Working && !ex.draft.isNullOrBlank())
            // Interpolation is a step in the process at work.(No Independent Line),After the harvest of small words(End/Writing summary)I'm the only one who can dance.
            if (target.steerIndex != null && note != null && !showSteps) "m$turn-${note.id}" else turnStartKey(turn, ex)
        }
        is ChatTarget.Reply -> turnStartKey(turn, ex)
        is ChatTarget.Files -> if (ex.files.isNotEmpty()) "f$turn" else turnStartKey(turn, ex)
        is ChatTarget.Status -> "r$turn"
        is ChatTarget.Call -> callStartKey(target.callId)
    }
}

/** The withdrawn interruption will not be displayed in the chat page and will be skipped when searching by location. */
private fun visibleSteer(ex: Exchange, index: Int): SteerNote? =
    ex.steers.filterNot { it.state == SteerState.Withdrawn }.getOrNull(index)

/** The beginning of this round: If there is a user bubble, jump to the bubble, otherwise return to the result card. */
private fun turnStartKey(turnIndex: Int, ex: Exchange): String =
    if (ex.goal.isNotEmpty()) "u$turnIndex" else "r$turnIndex"

private val ChatTarget.turnIndex: Int
    get() = when (this) {
        is ChatTarget.Message -> this.turnIndex
        is ChatTarget.Reply -> this.turnIndex
        is ChatTarget.Files -> this.turnIndex
        is ChatTarget.Status -> this.turnIndex
        is ChatTarget.Call -> -1
    }
