package com.wangzan101.ultronpro.core.proactive

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A piece of text that has been displayed successively for the same notification (same key); [atMs] is the sending time of that time. */
data class NoticeLine(val title: String, val text: String, val atMs: Long)

/**
 * Inbox: only in memory, up to [capacity] items, discard the oldest item when it is full; only the latest item will be kept for updates of the same notification key (moved to the latest position).
 * Some apps (such as WeChat) resend the same notification every time a sentence is sent, only changing the text, without a conversation-style message list:
 * This kind of notification also presses the button to record the different words that have been seen successively (from old to new, up to [historyLimit] paragraphs, and the same paragraph as the previous paragraph will not be recorded), so as to avoid the previous words being blocked.
 * Notifications with a message list will bring the previous messages themselves, without remembering them separately.
 * Also record two counts for the day: received (those that passed the whitelist) and filtered (those that passed the filtering and deduplication and entered the inbox); count from zero if the day is changed.
 */
class NoticeInbox(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val historyLimit: Int = HISTORY_LIMIT,
) {
    /**
     * [records] from old to new, each record is the latest status of this key; [day] is the day of counting (the epoch day of the local date).
     * The [history] button gives the text that has been seen successively (from old to new, the last paragraph is the text that records the present) when there is no message list.
     */
    data class Snapshot(
        val records: List<NoticeRecord>,
        val day: Long,
        val received: Int,
        val kept: Int,
        val history: Map<String, List<NoticeLine>> = emptyMap(),
    )

    private val records = LinkedHashMap<String, NoticeRecord>()
    private val history = HashMap<String, List<NoticeLine>>()
    private var day = today()
    private var received = 0
    private var kept = 0
    private val mutable = MutableStateFlow(Snapshot(emptyList(), day, 0, 0))
    val state: StateFlow<Snapshot> = mutable.asStateFlow()

    /** A notification that has passed the whitelist has arrived (regardless of whether it will be kept later). */
    @Synchronized fun noteReceived() {
        rollDay()
        received++
        publish()
    }

    /** Put in a filtered and overweighted record. */
    @Synchronized fun add(record: NoticeRecord) {
        rollDay()
        kept++
        records.remove(record.key)
        records[record.key] = record
        remember(record)
        while (records.size > capacity) records.remove(records.keys.first())
        dropOrphanHistory()
        publish()
    }

    /** Notifications that the user has viewed (clicked on or crossed out). */
    @Synchronized fun remove(key: String) {
        history.remove(key)
        if (records.remove(key) != null) publish()
    }

    /**
     * Check with the notification bar: [active] is the key for all notifications currently in the notification bar. Records that are not in the notification bar are removed (processed by the user during the lock screen, withdrawn by the App, etc.)
     * Time out - the wiretaps were untied and confiscated to the removed echo. A few were removed. Only once could you read the message bar: it was not "empty."
     */
    @Synchronized fun retainKeys(active: Set<String>): Int {
        val gone = records.keys.filter { it !in active }
        if (gone.isEmpty()) return 0
        gone.forEach { records.remove(it); history.remove(it) }
        publish()
        return gone.size
    }

    /** When an App is no longer checked, its records will be removed as well. */
    @Synchronized fun removePackages(keep: (String) -> Boolean) {
        if (records.values.removeAll { !keep(it.packageName) }) {
            dropOrphanHistory()
            publish()
        }
    }

    @Synchronized fun clear() {
        records.clear()
        history.clear()
        publish()
    }

    @Synchronized fun snapshot(): Snapshot {
        rollDay()
        publish()
        return mutable.value
    }

    /** If there is a message list, do not remember it separately (and discard the previous one); If it is the same as the previous paragraph, do not remember it; only keep the most recent [historyLimit] paragraph. */
    private fun remember(record: NoticeRecord) {
        if (record.messages.isNotEmpty()) {
            history.remove(record.key)
            return
        }
        val before = history[record.key].orEmpty()
        val last = before.lastOrNull()
        // Who said every part of the band?
        if (last != null && last.title == record.title && last.text == record.said) return
        history[record.key] = (before + NoticeLine(record.title, record.said, record.postedAtMs)).takeLast(historyLimit)
    }

    /** The key whose record is gone (squeezed out when full, removed by package name) will not retain its text record. */
    private fun dropOrphanHistory() {
        history.keys.retainAll(records.keys)
    }

    private fun today(): Long = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate().toEpochDay()

    private fun rollDay() {
        val now = today()
        if (now != day) { day = now; received = 0; kept = 0 }
    }

    private fun publish() {
        mutable.value = Snapshot(records.values.toList(), day, received, kept, HashMap(history))
    }

    companion object {
        const val DEFAULT_CAPACITY = 200
        const val HISTORY_LIMIT = 10
    }
}
