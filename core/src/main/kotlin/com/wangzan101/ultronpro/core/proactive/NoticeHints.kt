package com.wangzan101.ultronpro.core.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A "remarkable reminder": the image of the record and the reason for the model when it was determined to be [TriageDecision.Surface]. The text is from the circular (and model) and is shown only in the normal text.
 * [seen] means that the user has clicked on the reminder and it has been written into the reminder dialogue.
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

/** User response to alarms is based on App (in memory only, temporarily only, without prejudice to any behaviour). */
data class HintFeedback(
    /** The reminder was still clicked (seen). */
    val seen: Int = 0,
    /** Before clicking on the reminder, the user clicked on or crossed out the notification in the notification bar. */
    val dismissedUnseen: Int = 0,
)

/**
 * The ones that are "recognisable, unreadable": pure logic, only in memory, without touching anything other than a notice.
 *
 * [sync] is used to feed the records and judgment results of the inbox (only those that are judged to be worthy of reminder when the time is matched); [list] is the reminders that are still in the inbox (new ones first, up to [limit] items),
 * [unseen] is the number of items that have not been seen yet (the number on the capsule).
 * - Click on the reminder ([markSeen]): The items written into the reminder dialogue are recorded as seen, and the number of items is reset to zero; they remain in the [list] (used for counting on the active ability page).
 * - The record disappears from the inbox (the user clicks on or crosses out the notification, the App is no longer checked, and the function is turned off), and its reminder disappears; the user clicks on or crosses out the notification first and makes a note of [dismissed].
 * - Judgment is turned off (triageOn of [sync] is false): the list is cleared; the records of which ones have been seen are kept, and the ones that have been seen will no longer pop up when opened again.
 * - The feedback count ([State.feedback]) follows the process, and it is not clear whether the function is turned off (only two numbers are displayed on the active ability page for the time being).
 * - The same key is judged as worthy of reminder again: after viewing it, only the time when the notification is issued is newer than the time it was viewed before it is considered new.
 * - The notification has been updated and the new one has not yet been judged (or failed): keep the original one; remove it if it is not worth reminding after the judgment.
 * - When the [limit] number is exceeded, the oldest notification will be squeezed out, not counted, and will not appear again (unless that notification is updated and is deemed worthy of reminder).
 */
class NoticeHints(private val limit: Int = LIMIT) {
    data class State(val list: List<NoticeHint> = emptyList(), val feedback: Map<String, HintFeedback> = emptyMap()) {
        val unseen: Int get() = list.count { !it.seen }
        val seenTotal: Int get() = feedback.values.sumOf { it.seen }
        val dismissedUnseenTotal: Int get() = feedback.values.sumOf { it.dismissedUnseen }
    }

    private val items = HashMap<String, NoticeHint>()
    /** The time each key was sent: the same key that is not newer than it will no longer be counted as a new reminder. */
    private val acked = HashMap<String, Long>()
    private val feedback = HashMap<String, HintFeedback>()
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /** The inbox and judgment results have changed: [marks] Press the notification button, and the sending time and the record will count. */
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
            if (verdict == null) continue // Not yet or failed: the original one (if any) is retained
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

    /** The user clicks or cuts this notice in the notice box (the inbox is then removed): the note that has not been read "disposed without looking" is not yet taken care of. */
    @Synchronized fun dismissed(key: String) {
        val h = items.remove(key) ?: return
        if (!h.seen) bump(h.packageName) { it.copy(dismissedUnseen = it.dismissedUnseen + 1) }
        acked.remove(key)
        publish()
    }

    /** This notice should not have been received (recognised as a re-issued state, see [LiveUpdates]): Take it off. It's not handled by the user, but by "do it without looking." */
    @Synchronized fun withdraw(key: String) {
        if (items.remove(key) == null) return
        acked.remove(key)
        publish()
    }

    /**
     * The user clicked on the reminder, and [shown] these items have been written into the reminder dialogue: recorded as seen. Only the recognition key and the issuing time match——
     * During the writing process, the same notification was updated and new reminders came. Those that have not been shown to the user are still not seen.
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

    /** Only the latest [limit] items (according to the time of issue) are retained; the ones that are squeezed out are regarded as expired and recorded as processed (no longer appear, unless the notification is updated again). */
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
