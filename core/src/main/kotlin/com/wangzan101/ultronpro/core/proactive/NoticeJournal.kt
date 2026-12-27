package com.wangzan101.ultronpro.core.proactive

import kotlinx.serialization.Serializable

/**
 * A received notification text. [title] is the conversation name (person, group, or "incoming notification"), [sender] is the person speaking in the group (if not, it's null),
 * [text] is that sentence. The text is written by other apps or others.
 *
 * [keyId] is the hash of the notification key ([NoticeDedup.idOf], the original key cannot be traced backwards), [sig] is the fingerprint of this segment, and [styled] says it comes from a conversation-style notification:
 * These three items are only used to check "whether this part of this notice has been demerited," and after saving it, restarting it will also recognize it.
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
    /** This section has already been summarized in sections (Level 1, see [NoticeNotes]); If I can't summarize, I count it as done and won't post again. */
    val noted: Boolean = false,
    /** Group chat (true) and private chat (false) are not visible as null (see [NoticeRecord.group]). */
    val group: Boolean? = null,
)

/**
 * The appearance of the notification log: [sinceMs] This is when this one was first recorded, [entries] from old to new;
 * [cutMs] is because the number of entries is full of the last period that was squeezed out (if not squeezed, it is 0).
 */
@Serializable
data class NoticeJournalData(val version: Int = 1, val sinceMs: Long, val entries: List<NoticeEntry> = emptyList(), val cutMs: Long = 0)

/**
 * Notification Log (Level 0 of the day's message summary): Each received notification text is recorded by time (it has been whitelisted, filtered, deduplicated, cleaned, and split).
 * Unlike [NoticeInbox], when users open or check notifications, the message still appears — "What did you receive today" reads it.
 *
 * Pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine). Whether to save or when to save is determined by the call ([data] to specify how to save it,
 * When constructed, return it and continue from last time). During the lock screen, notifications are not read (after unlocking, only the notifications remain in the notification bar), so [sinceMs] remember when this one started being recorded,
 * Readers must clearly explain "from what time it starts, possibly incomplete."
 *
 * Only keep the nearest [keepMs] ([expire]; No new notices arrive, someone still needs to adjust), at most [capacity] entries, and when full, the oldest one is discarded.
 *
 * The same content in the same notification is recorded only once: notifications with session style are resent with the previous messages, identified by (who said, text, time);
 * Other notifications (WeChat or QQ, resend the same notification every time you send a message) are identified by the session name, speaker, and body. If it's the same as the previous notification, don't remember it.
 * The basis for recognition ([NoticeEntry.keyId], [NoticeEntry.sig]) is saved with the article, and after restarting, the same notification will not be resent as is.
 */
class NoticeJournal(
    data: NoticeJournalData? = null,
    private val capacity: Int = CAPACITY,
    private val keepMs: Long = KEEP_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ArrayDeque<NoticeEntry>()

    /** When did this one start (the first time it was built, or the last time [clear]). */
    var sinceMs: Long = data?.sinceMs ?: clock()
        private set

    /** The number of entries filled the latest segment of the one squeezed out; If not squeezed out, it is zero. */
    private var cutMs: Long = data?.cutMs ?: 0L

    /** When did this one become complete: the time when it started to be recorded, and when the entries were full, the old ones were squeezed out, and those that were removed were removed. */
    val completeSinceMs: Long get() = maxOf(sinceMs, cutMs)

    /**
     * Check if the incoming version has passed the retention period (which was removed from memory when created). Some of them are still kept in the file:
     * Readers should save it immediately, otherwise [expire] will never say "there have been changes" again, and the expired original text will remain in the file.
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

    /** Record the new content from a cleaned and dismantled record. Returned and wrote a few new passages. */
    fun add(record: NoticeRecord): Int {
        val keyId = NoticeDedup.idOf(record.key)
        var added = 0
        if (record.messages.isNotEmpty()) {
            val seen = entries.filterTo(ArrayList()) { it.styled && it.keyId == keyId }
            for (m in record.messages) {
                if (m.text.isBlank()) continue
                val sig = listOf(m.sender, m.text, m.atMs).hashCode()
                // Fingerprints are only 32 digits, and two different sentences will overlap: if you do, compare the original text again (the original text is in the log); only if it is exactly the same does it count as a demerit
                if (seen.any { it.sig == sig && it.sender == m.sender && it.text == m.text }) continue
                entries += NoticeEntry(
                    // The time the message itself is set by the notification app: if not, use the notification sending time; if it is later than the notification (incorrect or intentionally postponed to the future), it is also counted as notification.
                    // Otherwise, it won't expire and will be counted to some future day
                    record.packageName, m.atMs.takeIf { NoticeDedup.trusted(it, record.postedAtMs) }?.coerceAtMost(record.postedAtMs) ?: record.postedAtMs, record.title, m.sender, m.text,
                    keyId = keyId, sig = sig, styled = true, group = record.group,
                )
                seen += entries.last()
                added++
            }
        } else if (record.title.isNotBlank() || record.text.isNotBlank()) {
            val sig = listOf(record.title, record.sender, record.text).hashCode()
            val last = entries.lastOrNull { !it.styled && it.keyId == keyId }
            // If it's the same as the last notification, don't remember it (the app reposts the same notification as it is each time). "Same" means the original text must be exactly the same (fingerprints only have 32 digits),
            // And not long after: if more than half a day has passed, it's a new one (the same message sent again the next day), which needs to be remembered, otherwise it won't be included in that day's summary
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

    /** [fromMs] (including) to [toMs] (not included), from old to new. */
    fun between(fromMs: Long, toMs: Long): List<NoticeEntry> = entries.filter { it.atMs in fromMs until toMs }.sortedBy { it.atMs }

    /**
     * A paragraph summary ([DigestNote]) is written according to which notifications: it only records the app, session name, and start and end times, not which paragraphs it is—so it is provided
     * This app provides notifications between [fromMs] and [toMs] (inclusive); [title] If not null, only the session (calculated from the title using the same method as when saving sentences).
     * Compare the session names, see [ContactIdentity.displayName]). There may be several more paragraphs than the basis at the time (not cited during the same period). From old to new.
     */
    fun around(packageName: String, title: String?, fromMs: Long, toMs: Long): List<NoticeEntry> = entries
        .filter { it.packageName == packageName && it.atMs in fromMs..toMs && (title == null || ContactIdentity.displayName(it.title) == title) }
        .sortedBy { it.atMs }

    // ---- Sectional Summary (Level 1) What to use: What have you not summarized yet----

    /** There are still a few sections that haven't been summarized. */
    val pendingCount: Int get() = entries.count { !it.noted }

    /**
     * Which app should we summarize now: only look at the apps recognized by [eligible], which haven't been summarized yet; Accumulate enough [[dueCount] segments, or the oldest segment has passed [[dueAgeMs], which is considered due.
     * When all the items expire, I use the oldest one first. Null if not expiring. No timer: The caller asks when something happens.
     */
    fun due(nowMs: Long, eligible: (String) -> Boolean, dueCount: Int, dueAgeMs: Long): String? = entries
        .filter { !it.noted && eligible(it.packageName) }
        .groupBy { it.packageName }
        .filter { (_, list) -> list.size >= dueCount || nowMs - list.minOf { it.atMs } >= dueAgeMs }
        .minByOrNull { (_, list) -> list.minOf { it.atMs } }
        ?.key

    /** [fromMs] Between (including) and [[toMs] (not included), are there any unsummarized apps (in the [eligible] app?): If so, the daily summary during this period is available first, etc. */
    fun hasPending(fromMs: Long, toMs: Long, eligible: (String) -> Boolean): Boolean =
        entries.any { !it.noted && it.atMs in fromMs until toMs && eligible(it.packageName) }

    /** This app hasn't summarized the latest segments from old to new, at most [limit]. */
    fun pending(packageName: String, limit: Int): List<NoticeEntry> =
        entries.filter { !it.noted && it.packageName == packageName }.sortedBy { it.atMs }.take(limit)

    /** [done] These paragraphs have been summarized in sections (whether they are successful or not counts). Returns true with changes. */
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

    /** Remove those past the retention period. Returns true for those removed. Not only when new notifications arrive: no new notices, expiring ones must also be deleted. */
    fun expire(): Boolean = removeBefore(clock() - keepMs)

    /** [beforeMs] Remove previous ones (after the retention period, on the day the summary has been completed). Returns true for those removed. */
    fun removeBefore(beforeMs: Long): Boolean = entries.removeAll { it.atMs < beforeMs }

    /** When an app no longer aggregates (unchecked, disabled, not aggregated from it, erased), its records are removed as well. Returns true for those removed. */
    fun removePackages(keep: (String) -> Boolean): Boolean = entries.removeAll { !keep(it.packageName) }

    /**
     * This key ([keyId] is the hash of the notification key) is actually a repeatedly reposted state display (see [LiveUpdates]): it records from [sinceMs] and removes the segments that haven't been categorized yet.
     * Earlier (previous normal notifications on the same key) and inert (sentences already written, original text reserved for reference). Returns true for those removed.
     */
    fun removeKey(keyId: String, sinceMs: Long, untilMs: Long = Long.MAX_VALUE): Boolean =
        entries.removeAll { it.keyId == keyId && !it.noted && it.atMs in sinceMs..untilMs }

    /** Which apps are now keeping the original notification text (only the package name, no content). */
    fun packages(): Set<String> = entries.mapTo(LinkedHashSet()) { it.packageName }

    /** Clear them all and start memorizing from now on. */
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
