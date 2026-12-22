package com.wangzan101.ultronpro.core.proactive

import kotlinx.serialization.Serializable

/**
 * A message message was received. [title] is the name of the session (person or group, or "call-in notice" or something), [sender] is the person who speaks in the group (no null)
 * [text] is that sentence. The text is written by other apps and other people.
 *
 * [keyId] is the hash of the notification key ([NoticeDedup.idOf], the original key cannot be deduced backwards), [sig] is the fingerprint of this content, [styled] says that it comes from a notification with session style:
 * The three items are used to recognize "the message of this notice has not been recorded" and to re-open it after it was deposited.
 */
@Serializable
data class NoticeEntry(
    val packageName: String,
    val atMs: Long,
    val title: String,
    val sender: String? = null,
    val text: String,
    val keyId: String = "",
    val sig: Int = 0,
    val styled: Boolean = false,
    /** This paragraph has been summarized in sections (Level 1, see [NoticeNotes]); if the summary is not successful, it will be considered as done and will not be posted again. */
    val noted: Boolean = false,
    /** Group chat (true), private chat (false), null if not visible (see [NoticeRecord.group]). */
    val group: Boolean? = null,
)

/**
 * How the notification log is saved: [sinceMs] is when this log was started, [entries] from old to new;
 * [cutMs] is the latest period of time that was squeezed out because the number of items was full (it is 0 if it has not been squeezed out).
 */
@Serializable
data class NoticeJournalData(val version: Int = 1, val sinceMs: Long, val entries: List<NoticeEntry> = emptyList(), val cutMs: Long = 0)

/**
 * Notification log (0 level summarized in the message of the day): Each paragraph of the notification received is recorded by time (white list, filter, weight, washing, split).
 * Unlike [NoticeInbox], it's what you read here after you clicked and crossed the notice.
 *
 * Pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine). Whether to save to disk and when to save are decided by the caller ([data] gives the appearance of saving,
 * When it is returned during construction, it will continue from the last time). Notifications are not read while the screen is locked (only those left in the notification bar can be retrieved after unlocking), so [sinceMs] remember when this one was written,
 * The readers will be able to explain "from what point forward, possibly not fully".
 *
 * Only keep the most recent [keepMs] ones ([expire]; no new notifications will come, but someone will adjust them), up to [capacity] items, and the oldest ones will be discarded when full.
 *
 * The same content in the same notification is only remembered once: notifications with conversational style will carry the previous messages every time they are resent, click (who said it, text, time) to confirm;
 * Other notifications (WeChat, QQ will resend the same notification for each sentence) will be recognized by conversation name, speaker, and text. The notification will not be remembered if it is the same as the previous one.
 * The recognition basis ([NoticeEntry.keyId], [NoticeEntry.sig]) is saved with the entry. After restarting, the same notification will not be remembered again if it is resent as it is.
 */
class NoticeJournal(
    data: NoticeJournalData? = null,
    private val capacity: Int = CAPACITY,
    private val keepMs: Long = KEEP_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ArrayDeque<NoticeEntry>()

    /** When does this start (first time, last time [clear] was built)? */
    var sinceMs: Long = data?.sinceMs ?: clock()
        private set

    /** The latest period of time when the number of items is full and is squeezed out; if not squeezed out, it is 0. */
    private var cutMs: Long = data?.cutMs ?: 0L

    /** Since when is this portion complete: the time when the record is started, after the number of entries is full and the old ones are squeezed out, that is, the ones that are squeezed out. */
    val completeSinceMs: Long get() = maxOf(sinceMs, cutMs)

    /**
     * Check whether any of the copies read in have expired (already removed from the memory when they were created). If there are any, they are still in the file:
     * If you want to save it, then you have to save it once, or then [expire] will never say "changed" again, and the expired original is in the file.
     */
    val expiredOnLoad: Boolean

    init {
        expiredOnLoad = if (data != null) {
            entries.addAll(data.entries)
            expire()
        } else false
    }

    val size: Int get() = entries.size

    fun data(): NoticeJournalData = NoticeJournalData(sinceMs = sinceMs, entries = entries.toList(), cutMs = cutMs)

    /** Write down the new content in a cleaned and dismantled record. Go back and jot down a few paragraphs. */
    fun add(record: NoticeRecord): Int {
        val keyId = NoticeDedup.idOf(record.key)
        var added = 0
        if (record.messages.isNotEmpty()) {
            val seen = entries.filterTo(ArrayList()) { it.styled && it.keyId == keyId }
            for (m in record.messages) {
                if (m.text.isBlank()) continue
                val sig = listOf(m.sender, m.text, m.atMs).hashCode()
                // The fingerprints are only 32 bits, and the two different sentences will hit: they hit the original and they're the same
                if (seen.any { it.sig == sig && it.sender == m.sender && it.text == m.text }) continue
                entries += NoticeEntry(
                    // The message itself is filled out by App, which sends the notice: it is not sent out, and it is written later than the notice (in error, deliberately into the future), and it is written in the form of a notice
                    // Otherwise, it will not pass the expiration date and will be counted to a certain day in the future.
                    record.packageName, m.atMs.takeIf { NoticeDedup.trusted(it, record.postedAtMs) }?.coerceAtMost(record.postedAtMs) ?: record.postedAtMs, record.title, m.sender, m.text,
                    keyId = keyId, sig = sig, styled = true, group = record.group,
                )
                seen += entries.last()
                added++
            }
        } else if (record.title.isNotBlank() || record.text.isNotBlank()) {
            val sig = listOf(record.title, record.sender, record.text).hashCode()
            val last = entries.lastOrNull { !it.styled && it.keyId == keyId }
            // Just like the last time this was notified.(Every time you retransmit the same note, App)The original is the same.(The fingerprints are only. 32 bit),
            // And it's not long away: it's a new one more than half a day. Remember, it's not there that day
            val repeat = last != null && last.sig == sig && last.title == record.title && last.sender == record.sender &&
                last.text == record.text && record.postedAtMs - last.atMs < LearnTuning.REPEAT_WINDOW_MS
            if (!repeat) {
                entries += NoticeEntry(
                    record.packageName, record.postedAtMs, record.title, record.sender, record.text, keyId = keyId, sig = sig, group = record.group,
                )
                added++
            }
        }
        if (added > 0) {
            expire()
            while (entries.size > capacity) cutMs = maxOf(cutMs, entries.removeFirst().atMs)
        }
        return added
    }

    /** Between [fromMs] (inclusive) to [toMs] (exclusive), from oldest to newest. */
    fun between(fromMs: Long, toMs: Long): List<NoticeEntry> = entries.filter { it.atMs in fromMs until toMs }.sortedBy { it.atMs }

    /**
     * The paragraph summary ([DigestNote]) is based on which notifications are written: it only records the App, session name and start and end time, but does not record which paragraphs it is - so what is given is
     * Notifications of this App between [fromMs] to [toMs] (both inclusive); when [title] is not null, only the session (calculated from the title in the same way as when saving a sentence)
     * For session name comparison, see [ContactIdentity.displayName]). There may be a few more paragraphs than were based on at the time (that were not quoted during the same period). From old to new.
     */
    fun around(packageName: String, title: String?, fromMs: Long, toMs: Long): List<NoticeEntry> = entries
        .filter { it.packageName == packageName && it.atMs in fromMs..toMs && (title == null || ContactIdentity.displayName(it.title) == title) }
        .sortedBy { it.atMs }

    // ---- What to use for segmented summary (level 1): What has not been summarized yet ----

    /** There are a few paragraphs that have not been summarized yet. */
    val pendingCount: Int get() = entries.count { !it.noted }

    /**
     * Which App should be summarized now: only look at [eligible] recognized Apps that have not been summarized yet; if enough [dueCount] segments have been accumulated, or the oldest segment has passed [dueAgeMs], it will be considered expired.
     * When several are due, do the oldest one first. Null if not expired. Untimed: Asked by the caller when something happens.
     */
    fun due(nowMs: Long, eligible: (String) -> Boolean, dueCount: Int, dueAgeMs: Long): String? = entries
        .filter { !it.noted && eligible(it.packageName) }
        .groupBy { it.packageName }
        .filter { (_, list) -> list.size >= dueCount || nowMs - list.minOf { it.atMs } >= dueAgeMs }
        .minByOrNull { (_, list) -> list.minOf { it.atMs } }
        ?.key

    /** Is there anything between [fromMs] (inclusive) and [toMs] (exclusive) that has not been summarized (in the App recognized by [eligible]): If there is, the daily summary during this period will wait. */
    fun hasPending(fromMs: Long, toMs: Long, eligible: (String) -> Boolean): Boolean =
        entries.any { !it.noted && it.atMs in fromMs until toMs && eligible(it.packageName) }

    /** This App has not been summarized yet, from old to new, up to [limit] segments. */
    fun pending(packageName: String, limit: Int): List<NoticeEntry> =
        entries.filter { !it.noted && it.packageName == packageName }.sortedBy { it.atMs }.take(limit)

    /** [done] These paragraphs have been summarized in sections (success or failure will not count). Returns true if there are changes. */
    fun markNoted(done: List<NoticeEntry>): Boolean {
        if (done.isEmpty()) return false
        val ids = done.mapTo(HashSet()) { identity(it) }
        var changed = false
        for (i in entries.indices) {
            val e = entries[i]
            if (!e.noted && identity(e) in ids) {
                entries[i] = e.copy(noted = true)
                changed = true
            }
        }
        return changed
    }

    private fun identity(e: NoticeEntry) = listOf(e.packageName, e.keyId, e.sig, e.atMs, e.styled)

    /** Remove those that have expired. Returns true if removed. Not only when new notifications come in: if there are no new notifications, expired ones will also be deleted. */
    fun expire(): Boolean = removeBefore(clock() - keepMs)

    /** [beforeMs] Remove the previous ones (the day after the retention period and the summary has been completed). Returns true if removed. */
    fun removeBefore(beforeMs: Long): Boolean = entries.removeAll { it.atMs < beforeMs }

    /** When an App is no longer summarized (unchecked, disabled, not summarized from it, cleared), its records will be removed as well. Returns true if removed. */
    fun removePackages(keep: (String) -> Boolean): Boolean = entries.removeAll { !keep(it.packageName) }

    /**
     * This key ([keyId] is the hash of the notification key) is actually a status display that is repeatedly resent (see [LiveUpdates]): it removes the segments recorded from [sinceMs] that have not been segmented.
     * Earlier (previous normal notification on the same key) and already summarized immobility (the sentence has already been written, and the original text is left as a basis for it). Returns true if removed.
     */
    fun removeKey(keyId: String, sinceMs: Long, untilMs: Long = Long.MAX_VALUE): Boolean =
        entries.removeAll { it.keyId == keyId && !it.noted && it.atMs in sinceMs..untilMs }

    /** The original notification text of which apps are now retained (only the package name, without content). */
    fun packages(): Set<String> = entries.mapTo(LinkedHashSet()) { it.packageName }

    /** Clear all and start recording again from now on. */
    fun clear() {
        entries.clear()
        sinceMs = clock()
        cutMs = 0L
    }

    companion object {
        const val CAPACITY = 2_000
        /** How long to keep the original text: today and yesterday. */
        const val KEEP_MS = 48 * 3_600_000L
    }
}
