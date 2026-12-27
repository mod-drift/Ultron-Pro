package com.wangzan101.ultronpro.core.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A "noteworthy reminder": the appearance of the record when determined as [TriageDecision.Surface] and the reason the model wrote. All text comes from notifications (and models) and is only displayed as regular text.
 * [seen] is when the user has clicked on the reminder, and it has already been written into the reminder conversation.
 */
data class NoticeHint(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val reason: String,
    val seen: Boolean = false,
)

/** User responses to alerts are counted by app (only in memory, temporarily displayed, without affecting any behavior). */
data class HintFeedback(
    /** Notification was still on (I saw it). */
    val seen: Int = 0,
    /** Before even opening the notification, the user clicks or crosses out the notification in the notification bar. */
    val dismissedUnseen: Int = 0,
)

/**
 * The "worth reminding, haven't seen yet" points: pure logic, only in memory, not touching anything other than notifications.
 *
 * Feed the inbox records and judgment results from [sync] (only those with the sending time matching or deemed worthy of reminder count); [[list] are reminders still in the inbox (new ones first, up to [[limit]),
 * [unseen] is the number of strips (on the capsule) that have not yet been seen.
 * - Open Reminder ([markSeen]): The messages written in the reminder dialogue are marked as 'viewed', and the number of messages reset to zero; They remain in [list] (for counting on the active abilities page).
 * - Records disappear from the inbox (users open or uncheck notifications, apps no longer checked, feature disabled), and its notifications disappear; Record any clicks or crossed-out by the user before [dismissed].
 * - Decision to turn off (triageOn for [sync] is false): list cleared; Records of which posts you saw are kept, and when you open them again, those you saw won't show up.
 * - Feedback count ([State.feedback]) follows the process, and even when the function is closed, it's still unclear (for now, only two numbers are displayed on the active ability page).
 * - The same key is again judged as worth reminding: after viewing, only the notification issuance time is newer than the time it was viewed.
 * - Notification updated, new ones not yet judged (or failed): keep the original one for now; After judging, remove what isn't worth reminding.
 * - When exceeding [limit] entries, the oldest ones are squeezed out, not counted, and no longer appear again (unless that notification is updated again and deemed worthy of reminder).
 */
class NoticeHints(private val limit: Int = LIMIT) {
    data class State(val list: List<NoticeHint> = emptyList(), val feedback: Map<String, HintFeedback> = emptyMap()) {
        val unseen: Int get() = list.count { !it.seen }
        val seenTotal: Int get() = feedback.values.sumOf { it.seen }
        val dismissedUnseenTotal: Int get() = feedback.values.sumOf { it.dismissedUnseen }
    }

    private val items = HashMap<String, NoticeHint>()
    /** The time each key has viewed issuance is: no newer key, the same key no longer counts as a new notification. */
    private val acked = HashMap<String, Long>()
    private val feedback = HashMap<String, HintFeedback>()
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /** Inbox and judgment result have changed: [marks] Press the notification button; the sending time and record match to count. */
    @Synchronized fun sync(records: List<NoticeRecord>, marks: Map<String, TriageMark>, triageOn: Boolean) {
        val byKey = records.associateBy { it.key }
        items.keys.retainAll(byKey.keys)
        acked.keys.retainAll(byKey.keys)
        if (!triageOn) {
            items.clear()
            publish()
            return
        }
        for (r in records) {
            val mark = marks[r.key]?.takeIf { it.postedAtMs == r.postedAtMs }
            val verdict = (mark as? TriageMark.Done)?.verdict
            val old = items[r.key]
            if (verdict == null) continue // Not yet judged or failed: The original (if any) is reserved for now
            if (verdict.decision != TriageDecision.Surface) {
                items.remove(r.key)
                continue
            }
            if (old != null && old.postedAtMs >= r.postedAtMs) continue
            if ((acked[r.key] ?: Long.MIN_VALUE) >= r.postedAtMs) continue
            items[r.key] = NoticeHint(r.key, r.packageName, r.postedAtMs, r.title, r.said, verdict.reason)
        }
        trim()
        publish()
    }

    /** If the user clicks or crosses off this notification in the notification bar (then remove it from the inbox), they will mark it as "Handled without seeing it." */
    @Synchronized fun dismissed(key: String) {
        val h = items.remove(key) ?: return
        if (!h.seen) bump(h.packageName) { it.copy(dismissedUnseen = it.dismissedUnseen + 1) }
        acked.remove(key)
        publish()
    }

    /** This notice should not have been received (recognized as a repeatedly resent status display, see [LiveUpdates]): Remind to remove it. If it wasn't handled by the user, don't record 'it was handled without reading.' */
    @Synchronized fun withdraw(key: String) {
        if (items.remove(key) == null) return
        acked.remove(key)
        publish()
    }

    /**
     * The user clicked on the reminder, and [shown] These messages were already written into the reminder conversation: marked as viewed. Only the key and the release time match—
     * During the writing process, the same notification was updated again, and new reminders appeared. Those that hadn't been shown to the user yet still counted as unread.
     */
    @Synchronized fun markSeen(shown: List<NoticeHint>) {
        var changed = false
        for (s in shown) {
            val h = items[s.key] ?: continue
            if (h.seen || h.postedAtMs != s.postedAtMs) continue
            items[s.key] = h.copy(seen = true)
            acked[s.key] = maxOf(acked[s.key] ?: Long.MIN_VALUE, h.postedAtMs)
            bump(h.packageName) { it.copy(seen = it.seen + 1) }
            changed = true
        }
        if (changed) publish()
    }

    /** Keep only the latest [limit] entries (by date of issue); Items squeezed out are considered expired and marked as handled (no longer appearing unless the notification is updated again). */
    private fun trim() {
        if (items.size <= limit) return
        items.values.sortedByDescending { it.postedAtMs }.drop(limit).forEach {
            items.remove(it.key)
            acked[it.key] = maxOf(acked[it.key] ?: Long.MIN_VALUE, it.postedAtMs)
        }
    }

    private inline fun bump(pkg: String, f: (HintFeedback) -> HintFeedback) {
        feedback[pkg] = f(feedback[pkg] ?: HintFeedback())
    }

    private fun publish() {
        mutable.value = State(items.values.sortedByDescending { it.postedAtMs }, HashMap(feedback))
    }

    companion object {
        const val LIMIT = 50
    }
}
