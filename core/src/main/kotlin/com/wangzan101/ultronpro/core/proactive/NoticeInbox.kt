package com.wangzan101.ultronpro.core.proactive

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A segment of text that has been displayed in the same notification (same key) in sequence; [atMs] is the time of issuance of that time. */
data class NoticeLine(val title: String, val text: String, val atMs: Long)

/**
 * Inbox: Only in memory, up to [capacity] entries; if full, throw the oldest ones; For updates on the same notification button, only the latest update is left (moved to the newest position).
 * Some apps (like WeChat) resend the same notification with each sentence, only changing the body, and have a message list without conversation style:
 * For this type of notification, you can also press a button to record the different text you have seen in order (from oldest to newest, at most [historyLimit] paragraphs, and don't remember the same as the previous one), so that the previous text isn't overlooked.
 * Notifications with message lists include the previous messages and do not record them separately.
 * Also record two counts for the day: received (those that passed the whitelist) and post-screening (those that passed screening, deduplication, and entered the inbox); Swapping for a day starts from zero.
 */
class NoticeInbox(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val historyLimit: Int = HISTORY_LIMIT,
) {
    /**
     * [records] From oldest to newest, each key is in the latest state; [day] is the day the count is counted (the epoch day of the local date).
     * [[history] The key gives notifications without a message list and the text they have seen (from oldest to newest; the last paragraph records the current text).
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

    /** A notice about passing the whitelist arrived (regardless of whether it stayed later or not). */
    @Synchronized fun noteReceived() {
        rollDay()
        received++
        publish()
    }

    /** Enter a record that has been filtered and removed from excessive weight. */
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

    /** Notifications the user has already viewed (clicked or crossed out). */
    @Synchronized fun remove(key: String) {
        history.remove(key)
        if (records.remove(key) != null) publish()
    }

    /**
     * Compare it with the notification bar: [active] is the key for all notifications currently in the notification bar. Remove records not included (handled by the user during lock screen, recalled by the app,
     * Timed out—that listening session was unbinding, no removal callback received). Returned and removed a few entries. You can only use a notification box that was read once: if you can't read it, it's not 'empty.'
     */
    @Synchronized fun retainKeys(active: Set<String>): Int {
        val gone = records.keys.filter { it !in active }
        if (gone.isEmpty()) return 0
        gone.forEach { records.remove(it); history.remove(it) }
        publish()
        return gone.size
    }

    /** When an app is no longer checked, its records are removed as well. */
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

    /** Do not record messages with a list (and discard previously recorded ones); Just like the previous passage, I don't remember it; Keep only the most recent [historyLimit] paragraph. */
    private fun remember(record: NoticeRecord) {
        if (record.messages.isNotEmpty()) {
            history.remove(record.key)
            return
        }
        val before = history[record.key].orEmpty()
        val last = before.lastOrNull()
        // Each paragraph in the group includes who said it (see [NoticeRecord.said])
        if (last != null && last.title == record.title && last.text == record.said) return
        history[record.key] = (before + NoticeLine(record.title, record.said, record.postedAtMs)).takeLast(historyLimit)
    }

    /** Keys that are missing records (when full, squeezed out, or removed by package name) are also deleted, and its text records are not kept. */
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
