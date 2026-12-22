package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.chat.ui.answerParts
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.chat.ui.steerLabel
import com.wangzan101.ultronpro.chat.ui.steersAroundDraft

/**
 * One of the dialogue cards. [key] remains unchanged in the same conversation (click it when there is a running record number, click the position of this round in the conversation when there is no):
 * After loading earlier rounds, the ongoing round is entered into the dialogue, and the list will stay where it is.
 */
sealed interface ThreadItem {
    val key: String

    /** What you say (the original and the mission is in progress): small bubbles on the right; [note] is inserted in the following row ("Received, next adjust the current task"), not null. */
    data class User(override val key: String, val text: String, val note: String? = null) : ThreadItem

    /** A small line: a line that runs a round of harvests ( "We have done ✓") that used to run a App or a web page, or that is not done, stopped, and is still thinking about it. */
    data class Note(override val key: String, val text: String, val kind: CapsuleKind) : ThreadItem

    /**
     * The full text of the ULTRON-PRO response (as it is, Markdown, set out in the card); [streaming] was still written down.
     * [cut] was the one interrupted by the interpolation (slight as the dialogue page, and the following line "to be interrupted by your new news").
     */
    data class Answer(override val key: String, val text: String, val streaming: Boolean = false, val cut: Boolean = false) : ThreadItem
}

/** The back and forth of dialogue cards, with the old one at the top and the new one at the bottom; [hasEarlier] means there are earlier rounds that have not been loaded; [title] is the title of the dialogue (the first sentence). */
data class ChatThread(val items: List<ThreadItem>, val hasEarlier: Boolean = false, val title: String? = null) {
    /** Which item to stop at when opening: The latest sentence you said is placed at the top of the visible area, and reading starts from this question and answer; if there is nothing you said, start from the beginning. */
    val anchor: Int get() = items.indexOfLast { it is ThreadItem.User }.coerceAtLeast(0)
}

/** A round that has been recorded in the conversation, together with the apps and websites it has operated ([places], read from the running record; empty when it is pure chat and the record has been cleared). */
data class PastTurn(val turn: Turn, val places: List<String> = emptyList())

/**
 * How to arrange the back and forth of dialogue cards (pure logic): The rounds that have been recorded in the dialogue (the same as the dialogue page [com.wangzan101.ultronpro.chat.ConversationStore]) are first,
 * For those who haven’t recorded it yet, the task at this moment in this conversation will follow. For the round where the app was used, only one line and answer are left, leaving no steps, pictures and sources.
 * Arrange only the nearest [PAGE] wheel first, scroll to the top and then row more [PAGE] wheels forward.
 */
object CapsuleThreads {
    const val PAGE = 10

    /**
     * [past] is all the rounds recorded in this dialogue, the last [shown] round; [live] is the tasks that have not been recorded yet (see [liveTail]),
     * [livePlaces] gives the apps and websites they have operated; [summarizing] is the number of runs (run numbers) that are still being written after stopping.
     */
    fun build(
        past: List<PastTurn>, shown: Int, live: List<CardRun>, summarizing: Set<String> = emptySet(),
        livePlaces: (CardRun) -> List<String> = { emptyList() },
    ): ChatThread {
        val from = (past.size - shown).coerceAtLeast(0)
        val items = (from until past.size).flatMap { i -> pastItems(i, past[i], summarizing) } +
            live.flatMap { liveItems(it, livePlaces(it), summarizing) }
        val title = past.firstOrNull()?.turn?.userText ?: live.firstOrNull()?.run?.goal
        return ChatThread(items, hasEarlier = from > 0, title = title?.takeIf(String::isNotBlank))
    }

    /**
     * The conversation ([conversationId]) in the card has not been recorded into the conversation task: the recorded round has the same running record number (in [recorded]), use the one recorded;
     * If the record ends before it is started (canceled in the queue), only the recorded record will be viewed. The ones that are finished come first (those that finish first are at the top), and the ones that are in progress are last.
     */
    fun liveTail(runs: List<CardRun>, conversationId: String, recorded: Set<String>): List<CardRun> {
        val mine = runs.filter { r ->
            r.run.conversationId == conversationId && (r.run.runId?.let { it !in recorded } ?: r.kind.active)
        }
        val (active, ended) = mine.partition { it.kind.active }
        return ended.reversed() + active
    }

    /** The round of writing down: what you said (and what you interrupted), the line when you operated the App, the answer or the reason why it was not done; the ones that were stopped are the explanations that were added after the stop. */
    fun pastItems(index: Int, t: PastTurn, summarizing: Set<String> = emptySet()): List<ThreadItem> {
        val turn = t.turn
        val base = turn.runId?.let { "r$it" } ?: "p$index"
        // The front desk returns, the front desk reports are normal
        val kind = when {
            Conversation.replied(turn) -> CapsuleKind.Done
            turn.status == "cancelled" -> CapsuleKind.Cancelled
            else -> CapsuleKind.Failed
        }
        val answer = when (kind) {
            CapsuleKind.Done -> answerParts(turn.outcome).first
            CapsuleKind.Failed -> DeskTurn.failure(turn) ?: turn.outcome
            else -> Conversation.stopSummary(turn).orEmpty()
        }
        // The original phrase, and then the inserted phrase; the paragraph that was already completed before the plug, and that was interrupted by it, is in front of it (same as the dialogue page)
        val users = listOfNotNull(turn.userText.takeIf(String::isNotBlank)?.let { ThreadItem.User("$base-u0", it) }) +
            turn.steers.withIndex().filter { it.value.isNotBlank() }.flatMap { (i, text) ->
                listOfNotNull(
                    turn.finishedReplies.getOrNull(i)?.takeIf(String::isNotBlank)?.let { ThreadItem.Answer("$base-f${i + 1}", it) },
                    turn.interruptedReplies.getOrNull(i)?.takeIf(String::isNotBlank)?.let { ThreadItem.Answer("$base-c${i + 1}", it, cut = true) },
                    ThreadItem.User("$base-u${i + 1}", text),
                )
            }
        return users + ended(base, kind, t.places, answer, pending = kind == CapsuleKind.Cancelled && turn.runId in summarizing)
    }

    /** One thing that has not yet been recorded in the conversation: the answer is written down as it goes on, and when you answer and agree, it is the question, and the end is the same as what was written down. */
    fun liveItems(r: CardRun, places: List<String>, summarizing: Set<String> = emptySet()): List<ThreadItem> {
        val run = r.run
        val base = run.runId?.let { "r$it" } ?: "l${run.key}"
        // When the task is waiting for the user to process, the guidance will not take effect until it is continued. Please insert the small print below to make it clear.
        val paused = r.kind == CapsuleKind.NeedTakeover || r.kind == CapsuleKind.NeedConfirm ||
            r.kind == CapsuleKind.NeedAnswer || r.kind == CapsuleKind.NeedStep || r.kind == CapsuleKind.Held
        // The original words, and the words in progress (with the same passage as the dialogue page); the paragraph that was already completed before the insertion and interrupted by it is in front of it.
        // The plugin that has not been given to the model is followed by the reply that is being written (like the dialogue page, see steersAroundDraft)
        fun steer(n: SteerNote) = listOfNotNull(
            n.finished?.takeIf(String::isNotBlank)?.let { ThreadItem.Answer("$base-f${n.id}", it) },
            n.interrupted?.takeIf(String::isNotBlank)?.let { ThreadItem.Answer("$base-c${n.id}", it, cut = true) },
            ThreadItem.User("$base-s${n.id}", n.text, steerLabel(n.state, paused)),
        )
        val (joined, waiting) = steersAroundDraft(run.steers)
        val user = listOfNotNull(run.goal.takeIf(String::isNotBlank)?.let { ThreadItem.User("$base-u0", it) }) + joined.flatMap(::steer)
        val rest = when (val s = run.state) {
            is TaskState.Succeeded -> ended(base, CapsuleKind.Done, places, s.answer)
            is TaskState.Failed -> ended(base, CapsuleKind.Failed, places, s.reason)
            TaskState.Cancelled -> ended(base, CapsuleKind.Cancelled, places, "", pending = run.runId in summarizing)
            else -> {
                val note = if (places.isNotEmpty()) ThreadItem.Note("$base-n", appLine(places, r.kind), r.kind) else null
                val answer = when (val c = CapsuleCards.content(r)) {
                    is CardContent.Question -> ThreadItem.Answer("$base-a", c.prompt)
                    is CardContent.Confirm -> ThreadItem.Answer("$base-a", c.title + "\n" + c.body)
                    is CardContent.Takeover -> ThreadItem.Answer("$base-a", listOf(c.need, c.body).filter(String::isNotBlank).joinToString("\n"))
                    is CardContent.Held -> ThreadItem.Note("$base-a", c.why, r.kind)
                    else -> run.exchange?.draft?.takeIf(String::isNotBlank)
                        ?.let { ThreadItem.Answer("$base-a", it, streaming = true) }
                        // Still not writing: what is it doing at this moment?
                        ?: ThreadItem.Note("$base-a", r.line, r.kind).takeIf { note == null && r.line.isNotBlank() }
                }
                listOfNotNull(note, answer)
            }
        }
        return user + rest + waiting.flatMap(::steer)
    }

    /**
     * The end of the round: the line when the App was operated (pure chat only has a line when it is not completed or stopped), and then the full text of the answer.
     * The following line, which was written after [pending] stopped, is "in the process of sorting out what has been done..."
     */
    private fun ended(base: String, kind: CapsuleKind, places: List<String>, answer: String, pending: Boolean = false): List<ThreadItem> {
        val line = when {
            places.isNotEmpty() -> appLine(places, kind)
            kind == CapsuleKind.Failed -> CapsuleCards.status(kind)
            kind == CapsuleKind.Cancelled -> CapsuleCards.status(kind)
            else -> null
        }
        val text = answer.trim()
        return listOfNotNull(
            line?.let { ThreadItem.Note("$base-n", it, kind) },
            if (pending && text.isEmpty()) ThreadItem.Note("$base-s", StatusCopy.STOP_SUMMARIZING, kind) else null,
            text.takeIf(String::isNotEmpty)?.let { ThreadItem.Answer("$base-a", it) },
        )
    }

    /** The line that operated the App harvest: "We have done the Zong-seon, the Zing-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-Tai-e-Kai-Tai-Tai-Kai-Tai-Tai-Tai-Kai-e-Ki-Ki-Ki-Ki-Ki-Ki-Ki-Ki-Khi-Ki-Ki-Ki-Tai-Ki-Ki-K-Ki */
    fun appLine(places: List<String>, kind: CapsuleKind): String {
        val where = places.take(2).joinToString(tr(R.string.list_sep)) + if (places.size > 2) tr(R.string.and_more) else ""
        val mark = if (kind == CapsuleKind.Done) "✓ " else ""
        return "$mark$where · ${CapsuleCards.status(kind)}"
    }

    /** This round of operated App and website (active for package names or "web domain names") is re-inversely re-numbered; the package name is changed to App. */
    fun places(acts: List<RunEvent.Activity>, appLabel: (String) -> String): List<String> =
        acts.mapNotNull { a ->
            val t = a.target?.trim().orEmpty()
            when {
                t.startsWith(SITE_PREFIX) -> t.removePrefix(SITE_PREFIX).trim().ifEmpty { null }
                PACKAGE_NAME_RE.matches(t) -> appLabel(t)
                else -> null
            }
        }.distinct()

    /** The object on the screen of the website in the running record is written as "Web site." <Domain Name>」。 */
    private const val SITE_PREFIX = "Website "
}
