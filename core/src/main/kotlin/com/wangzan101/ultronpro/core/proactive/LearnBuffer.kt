package com.wangzan101.ultronpro.core.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What did the user do with this system notification: We saw it from the system ourselves (the reason for the removal of the monitor), not what was written in the notification. */
enum class LearnOutcome {
    /** The project is being implemented in the following areas: */
    None,
    /** Clicked. */
    Opened,
    /** Crossed out individually. */
    Dismissed,
}

/**
 *Leave a note to be summarized. [title] and [text] are the cleaned notification text (written by a third party and cannot be trusted). They are cleared after summarizing ([state] is Done).
 * Only leave the topics ([topics]) it is classified to, so that those topics can be counted when clicking/crossing out later.
 * [sig] is the fingerprint of the current text of this key (the first 8 bytes of SHA-256; the text is cleared after the text is summarized, so it can only be compared), the same text of the same key
 * Only remembered once within [LearnTuning.REPEAT_WINDOW_MS].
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
    /** Whether this notification comes from a group chat (true) or a private chat (false); it is not visible and is null (see [NoticeRecord.group]). We dismantled it according to the way the notice was written, not what the model said. */
    val group: Boolean? = null,
    /** The last time this text appeared (reposting it as it is is counted): it is considered new only if it appears long enough (see [LearnTuning.REPEAT_WINDOW_MS]). */
    val seenAtMs: Long = postedAtMs,
    /** [title] is the name of the speaker, not the session (see [NoticeRecord.titleIsSpeaker]): do not use it to identify the contact. */
    val titleIsSpeaker: Boolean = false,
) {
    enum class State { Pending, Sending, Done }
}

/**
 * The event buffer used for summary: only in memory (it will be gone when the process is gone, it is acceptable: summary is to save statistics), and the inbox is managed separately——
 * After the records in the inbox are clicked or crossed out, the events here are still there. The maximum number is [capacity]. When it is full, the oldest ones that have been summarized will be discarded first, and then the oldest ones that are yet to be summarized (the ones that are being sent will not be discarded).
 * Not thread-safe: all are raised in the ProactiveRuntime serial coroutine; the interface is read-only [state].
 */
class LearnBuffer(private val capacity: Int = LearnTuning.BUFFER_CAP) {
    /** Number given to the interface: There are a few left in total, and several of them need to be summarized. */
    data class Summary(val total: Int = 0, val pending: Int = 0)

    private val events = ArrayList<LearnEvent>()
    /** The key that has just been recognized as status display and the event has been removed (see [forgetKey]): it will not be searched back when it is clicked or crossed out. */
    private val withdrawn = HashSet<String>()
    private var seq = 0L
    private val mutable = MutableStateFlow(Summary())
    val state: StateFlow<Summary> = mutable.asStateFlow()

    /**
     * One message has been received in the inbox (cleaned). The same title and text with the same key are only recorded once within [LearnTuning.REPEAT_WINDOW_MS]
     * (The ones that have been sent for a longer period of time are new ones, such as the same sentence sent again the next day); they are all empty and not remembered. Make a note of returning true.
     *
     * [newMessages] are the few messages in the message list of this notification that are only seen this time (conversation style notifications; see [NoticeDedup.admit]): if any,
     * The sentence used to summarize is them (from old to new, leaving the new one if it can’t be put down), not the text of the notice - the text is often empty, or only the last sentence,
     * If you only read the text, you won’t be able to summarize the first few sentences you saved while locking the screen. The original text of the judgment and notification also depends on the message list.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()): Boolean {
        val title = NoticeFilter.clean(record.title, LearnTuning.TITLE_MAX)
        val text = NoticeFilter.clean(if (newMessages.isEmpty()) record.said else lines(newMessages), LearnTuning.TEXT_MAX)
        if (title.isEmpty() && text.isEmpty()) return false
        val sig = fingerprint(title + "\u0000" + text)
        // The same text: "It was only reissued as soon as it last appeared (a circular that was not run by a person was reissued by App, not every half day), so just write down "just happened again"
        // It's the new one when it's quiet enough to show up again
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

    /** Combine several messages into one sentence (with who said it, from oldest to newest): at most [LearnTuning.NEW_LINES_MAX] messages, with a total of no more than [LearnTuning.TEXT_MAX] words. Leave a new message if it cannot fit. */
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
     * The system says that this notification has been clicked/crossed out: it will be recorded on the latest event of this key (the user clicked on the current text in the notification bar), and will only be recorded once.
     * For the item that has been summarized, the topic to which it belongs is returned (added to the topic pool by the caller); otherwise, empty is returned.
     */
    fun outcome(key: String, outcome: LearnOutcome): Set<String> {
        // The situation is a state of affairs: its events have been removed, and finding back only leads to earlier, unrelated notifications on the same key, and then cutting this point off to the subject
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
     * Which App should be sent now: only look at [eligible] recognized Apps to be summarized; enough [LearnTuning.DUE_COUNT] items have been saved, or the oldest one has been passed
     * [LearnTuning.DUE_AGE_MS], even if it expires. When several expire, the oldest one is issued first. Null if not expired.
     */
    fun due(nowMs: Long, eligible: (String) -> Boolean): String? = events
        .filter { it.state == LearnEvent.State.Pending && eligible(it.packageName) }
        .groupBy { it.packageName }
        .filter { (_, list) -> list.size >= LearnTuning.DUE_COUNT || nowMs - list.minOf { it.postedAtMs } >= LearnTuning.DUE_AGE_MS }
        .minByOrNull { (_, list) -> list.minOf { it.postedAtMs } }
        ?.key

    val pendingCount: Int get() = events.count { it.state == LearnEvent.State.Pending }

    /**
     * This key is actually a status display that is repeatedly resent (see [LiveUpdates]): it is collected from [sinceMs] and removes the ones that have not yet been sent out.
     * The earlier batch that is being sent is not moved (the batch that is being sent is canceled first by the caller). Returns true if removed.
     * Clicking on or crossing out this notification does not count as feedback on a topic (see [outcome]) until a new one is accepted on this button.
     */
    fun forgetKey(key: String, sinceMs: Long): Boolean {
        withdrawn += key
        // Only the re-transmitting: a lot of Apps, all push-offs are shared with a notice key, and the normal notice on the same key earlier cannot be lost
        val gone = events.removeAll { it.key == key && it.state == LearnEvent.State.Pending && it.postedAtMs >= sinceMs }
        if (gone) publish()
        return gone
    }

    /** Open a batch: The oldest of this App has the most [LearnTuning.BATCH_MAX] items to be summarized, and is marked as in progress. */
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

    /** The current batch as it is sent (clicking on/crossing out may have arrived after it was sent out), in the order when it was sent out. */
    fun sending(): List<LearnEvent> = events.filter { it.state == LearnEvent.State.Sending }
        .sortedWith(compareBy({ it.postedAtMs }, { it.seq }))

    /** This batch was not shipped (the lock screen was cancelled, the budget was used up, the switch was changed): it is still to be summarized. */
    fun abort() {
        events.replaceAll { if (it.state == LearnEvent.State.Sending) it.copy(state = LearnEvent.State.Pending) else it }
        publish()
    }

    /** This batch failed (timeout, model error, reply cannot be read): discard, do not try again. Returned and lost a few. */
    fun fail(): Int {
        val before = events.size
        events.removeAll { it.state == LearnEvent.State.Sending }
        publish()
        return before - events.size
    }

    /** This batch is summarized: write down the topics that each item belongs to according to seq, and clear the text. */
    fun finish(topicsBySeq: Map<Long, Set<String>>) {
        events.replaceAll {
            if (it.state != LearnEvent.State.Sending) it
            else it.copy(state = LearnEvent.State.Done, title = "", text = "", topics = topicsBySeq[it.seq].orEmpty())
        }
        publish()
    }

    /** The topic [from] is merged into [into] by the user: the one pointed to in the event is changed to the one it refers to (the click/crossout that arrived later is counted as that one). */
    fun remapTopic(from: String, into: String) {
        events.replaceAll { if (from in it.topics) it.copy(topics = it.topics - from + into) else it }
    }

    /** The topic has been deleted: it is no longer pointed to in the event. */
    fun forgetTopics(ids: Set<String>) {
        if (ids.isEmpty()) return
        events.replaceAll { if (it.topics.any(ids::contains)) it.copy(topics = it.topics - ids) else it }
    }

    /** Events from apps that are no longer being collected (unchecked and not summarized from it) are removed together; the batch that is being sent is not moved (cancelled by the caller first). */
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
        /** Separation between two messages when merging into one sentence (cleaning will merge line breaks into spaces, so no line breaks are needed). */
        const val LINE_BREAK = " / "

        /** Text fingerprint: SHA-256 ex-8 bytes (in 32 bits, two different sentences, "Aa" and "BB" will be hit). Only used in memory. */
        fun fingerprint(s: String): Long {
            val d = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }
    }
}
