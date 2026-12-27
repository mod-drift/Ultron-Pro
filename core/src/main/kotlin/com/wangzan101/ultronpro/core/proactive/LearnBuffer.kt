package com.wangzan101.ultronpro.core.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What did the user do with this system notification: it was something we saw ourselves from the system (the reason for the removal of the monitor), not something written in the notification. */
enum class LearnOutcome {
    /** Still in the notification bar, or cleared by "Clear All" (doesn't explain anything). */
    None,
    /** He clicked on it. */
    Opened,
    /** Individually crossed out. */
    Dismissed,
}

/**
 * A notice to be summarized. [title], [[[text] are cleaned notification text (written by a third party, not trusted). After summarizing ([state] is Done), then clear it.
 * Only leave which topics it is assigned to ([topics]), so that later clicks/cross-outs can also be counted on those topics.
 * [sig] is the fingerprint of the text at the time of this key (the first 8 bytes of SHA-256; Once the text is summarized, it is cleared; it can only be compared), the same key, the same text
 * Only once is recorded within [LearnTuning.REPEAT_WINDOW_MS].
 */
data class LearnEvent(
    val seq: Long,
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val outcome: LearnOutcome = LearnOutcome.None,
    val state: State = State.Pending,
    val topics: Set<String> = emptySet(),
    val sig: Long = 0,
    /** Is this notification from a group chat (true) or a private message (false)? It is not noticeable as null (see [NoticeRecord.group]). We broke it down according to the notification's wording, not the model's explanation. */
    val group: Boolean? = null,
    /** The most recent time this text appeared (even if reposted as-is): only when it appeared long enough before it is considered new (see [LearnTuning.REPEAT_WINDOW_MS]). */
    val seenAtMs: Long = postedAtMs,
    /** [title] is the speaker's name, not the conversation's name (see [NoticeRecord.titleIsSpeaker]): do not use it as the contact person. */
    val titleIsSpeaker: Boolean = false,
) {
    enum class State { Pending, Sending, Done }
}

/**
 * Event buffers for induction: only in memory (if the process disappears, it's gone, acceptable: induction is basically about collecting statistics), and inbox each manages their own way—
 * Even after the records in the inbox are opened or crossed out, the events here still remain. At most [capacity] bars, when full, discard the oldest inductive, then discard the oldest induction (not discarded after sending).
 * Non-thread-safe: all the proactiveRuntime serial coroutines are upscaled; Interface read-only [state].
 */
class LearnBuffer(private val capacity: Int = LearnTuning.BUFFER_CAP) {
    /** Number for the interface: a total of several entries remain, some of which are to be summarized. */
    data class Summary(val total: Int = 0, val pending: Int = 0)

    private val events = ArrayList<LearnEvent>()
    /** Keys that have just been identified as status display or have been removed from events (see [forgetKey]): When clicked or crossed out, do not look back. */
    private val withdrawn = HashSet<String>()
    private var seq = 0L
    private val mutable = MutableStateFlow(Summary())
    val state: StateFlow<Summary> = mutable.asStateFlow()

    /**
     * An inbox received one (already cleaned). The same key and the same title and body text are recorded only once within [LearnTuning.REPEAT_WINDOW_MS].
     * (The longer interval is a new one, like the same message sent again the next day); All are empty and forgotten. Noted that it returns true.
     *
     * [newMessages] are the few items in the notification list that I just saw this time (session-style notifications; See [NoticeDedup.admit]): If there is,
     * The phrase used for summarization is these (from old to new, keeping new when you can't let go), not the body of the notification—the body is often empty or only has the last sentence,
     * If you only read the main text, the first few sentences saved during the lock screen can't be summarized. The original text of the judgment and notification is also based on the message list.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()): Boolean {
        val title = NoticeFilter.clean(record.title, LearnTuning.TITLE_MAX)
        val text = NoticeFilter.clean(if (newMessages.isEmpty()) record.said else lines(newMessages), LearnTuning.TEXT_MAX)
        if (title.isEmpty() && text.isEmpty()) return false
        val sig = fingerprint(title + "\u0000" + text)
        // Same text: the last time it appeared is just a resend (a notification that no one manages is repeatedly reposted by the app and can't be counted every half day). Just note "just appeared again";
        // Only after long silence did it reappear again
        val i = events.indexOfLast { it.key == record.key && it.sig == sig }
        if (i >= 0 && kotlin.math.abs(record.postedAtMs - events[i].seenAtMs) < LearnTuning.REPEAT_WINDOW_MS) {
            events[i] = events[i].copy(seenAtMs = maxOf(events[i].seenAtMs, record.postedAtMs))
            return false
        }
        withdrawn.remove(record.key)
        events += LearnEvent(
            ++seq, record.key, record.packageName, record.postedAtMs, title, text, sig = sig, group = record.group,
            titleIsSpeaker = record.titleIsSpeaker,
        )
        evict()
        publish()
        return true
    }

    /** Several messages combined into one sentence (with someone saying it, from old to new): up to [LearnTuning.NEW_LINES_MAX] words, no more than [LearnTuning.TEXT_MAX] in total; if you can't let go, keep the new one. */
    private fun lines(messages: List<NoticeMessage>): String {
        val picked = ArrayList<String>()
        var chars = 0
        for (m in messages.asReversed()) {
            if (picked.size >= LearnTuning.NEW_LINES_MAX) break
            val line = NoticeFilter.clean(listOfNotNull(m.sender, m.text).joinToString(": "), LearnTuning.TEXT_MAX)
            if (line.isEmpty()) continue
            val cost = line.length + if (picked.isEmpty()) 0 else LINE_BREAK.length
            if (picked.isNotEmpty() && chars + cost > LearnTuning.TEXT_MAX) break
            picked += line
            chars += cost
        }
        return picked.asReversed().joinToString(LINE_BREAK)
    }

    /**
     * The system says this notification has been clicked/crossed out: it is recorded on the latest event (the user clicked the current text in the notification bar), only once.
     * For the already summarized item, return the topic it is assigned to (the caller adds it to the topic pool); Otherwise, it returns empty.
     */
    fun outcome(key: String, outcome: LearnOutcome): Set<String> {
        // What was handled was a status display: its event has been removed. Searching back will only find earlier, unrelated notifications on the same key, and counting this open/cross-off notification as the header of that topic
        if (withdrawn.remove(key)) return emptySet()
        if (outcome == LearnOutcome.None) return emptySet()
        val i = events.indexOfLast { it.key == key }
        if (i < 0) return emptySet()
        val e = events[i]
        if (e.outcome != LearnOutcome.None) return emptySet()
        events[i] = e.copy(outcome = outcome)
        return if (e.state == LearnEvent.State.Done) e.topics else emptySet()
    }

    /**
     * Which app should you post now: only look at the apps you recognize [eligible] and those to summarize; Accumulate enough [LearnTuning.DUE_COUNT] bars, or the oldest one has passed
     * [LearnTuning.DUE_AGE_MS], even if it expires. When all of them expire, the oldest one is sent first. Null if not expiring.
     */
    fun due(nowMs: Long, eligible: (String) -> Boolean): String? = events
        .filter { it.state == LearnEvent.State.Pending && eligible(it.packageName) }
        .groupBy { it.packageName }
        .filter { (_, list) -> list.size >= LearnTuning.DUE_COUNT || nowMs - list.minOf { it.postedAtMs } >= LearnTuning.DUE_AGE_MS }
        .minByOrNull { (_, list) -> list.minOf { it.postedAtMs } }
        ?.key

    val pendingCount: Int get() = events.count { it.state == LearnEvent.State.Pending }

    /**
     * This key is actually a repeatedly resent state display (see [LiveUpdates]): it retracts from [sinceMs] and removes the few that have not yet been sent for summarization.
     * The earlier batch that is currently being sent remains unmoved (the incoming batch cancels it first). Returns true for those removed.
     * After this notification, it is clicked and crossed out, which does not count as feedback on the topic (see [outcome]), until a new one is accepted on that key.
     */
    fun forgetKey(key: String, sinceMs: Long): Boolean {
        withdrawn += key
        // Just remove this batch of reposts received: many apps share a notification button for all push notifications, and the earlier normal notification on the same button cannot be dropped along with it
        val gone = events.removeAll { it.key == key && it.state == LearnEvent.State.Pending && it.postedAtMs >= sinceMs }
        if (gone) publish()
        return gone
    }

    /** Open a batch: The oldest items in this app have the most [LearnTuning.BATCH_MAX] entries, marked as in progress. */
    fun begin(packageName: String): List<LearnEvent> {
        check(events.none { it.state == LearnEvent.State.Sending }) { "a batch is already in flight" }
        val picked = events.filter { it.state == LearnEvent.State.Pending && it.packageName == packageName }
            .sortedWith(compareBy({ it.postedAtMs }, { it.seq }))
            .take(LearnTuning.BATCH_MAX)
            .map { it.seq }.toSet()
        events.replaceAll { if (it.seq in picked) it.copy(state = LearnEvent.State.Sending) else it }
        publish()
        return sending()
    }

    /** The current appearance of the batch (clicking/crossing it off may have arrived after it was sent), in the order it was sent. */
    fun sending(): List<LearnEvent> = events.filter { it.state == LearnEvent.State.Sending }
        .sortedWith(compareBy({ it.postedAtMs }, { it.seq }))

    /** This batch didn't work out (lock screen canceled, budget ran out, switches changed): as usual, just to summarize. */
    fun abort() {
        events.replaceAll { if (it.state == LearnEvent.State.Sending) it.copy(state = LearnEvent.State.Pending) else it }
        publish()
    }

    /** This batch failed (timeout, model error, unreadable reply): discarded, no retry. Returned several lost lines. */
    fun fail(): Int {
        val before = events.size
        events.removeAll { it.state == LearnEvent.State.Sending }
        publish()
        return before - events.size
    }

    /** This batch is summarized: jot down each topic by seq, clear the text. */
    fun finish(topicsBySeq: Map<Long, Set<String>>) {
        events.replaceAll {
            if (it.state != LearnEvent.State.Sending) it
            else it.copy(state = LearnEvent.State.Done, title = "", text = "", topics = topicsBySeq[it.seq].orEmpty())
        }
        publish()
    }

    /** Topic [from] was merged by the user into [[into]: the event points to which one it refers to (later when clicked/crossed out counts to that one). */
    fun remapTopic(from: String, into: String) {
        events.replaceAll { if (from in it.topics) it.copy(topics = it.topics - from + into) else it }
    }

    /** The topic was deleted: the event no longer points to it. */
    fun forgetTopics(ids: Set<String>) {
        if (ids.isEmpty()) return
        events.replaceAll { if (it.topics.any(ids::contains)) it.copy(topics = it.topics - ids) else it }
    }

    /** Remove events from apps you no longer accept (unchecked, do not summarize from it); The batch that was sent remains unchanged (canceled by the caller first). */
    fun purge(keep: (String) -> Boolean) {
        if (events.removeAll { it.state != LearnEvent.State.Sending && !keep(it.packageName) }) publish()
    }

    fun clear() {
        events.clear()
        publish()
    }

    private fun evict() {
        while (events.size > capacity) {
            val i = events.indexOfFirst { it.state == LearnEvent.State.Done }
                .takeIf { it >= 0 } ?: events.indexOfFirst { it.state == LearnEvent.State.Pending }
            if (i < 0) break
            events.removeAt(i)
        }
    }

    private fun publish() {
        mutable.value = Summary(events.size, pendingCount)
    }

    private companion object {
        /** When merging into one sentence, the separation between two messages (cleaning will merge line breaks into spaces, so no line breaks are needed). */
        const val LINE_BREAK = " / "

        /** Text fingerprint: the first 8 bytes of SHA-256 (with 32-bit hashCode, two different sentences like "Aa" and "BB" collide). Only used in memory. */
        fun fingerprint(s: String): Long {
            val d = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }
    }
}
