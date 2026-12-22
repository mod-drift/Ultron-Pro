package com.wangzan101.ultronpro.proactive

import android.service.notification.NotificationListenerService
import com.wangzan101.ultronpro.core.proactive.ContactPool
import com.wangzan101.ultronpro.core.proactive.ContactPoolData
import com.wangzan101.ultronpro.core.proactive.DayDigest
import com.wangzan101.ultronpro.core.proactive.DigestData
import com.wangzan101.ultronpro.core.proactive.DigestNote
import com.wangzan101.ultronpro.core.proactive.DigestPool
import com.wangzan101.ultronpro.core.proactive.LearnBuffer
import com.wangzan101.ultronpro.core.proactive.LearnOutcome
import com.wangzan101.ultronpro.core.proactive.LearnTuning
import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeJournalData
import com.wangzan101.ultronpro.core.proactive.SpanDigest
import com.wangzan101.ultronpro.core.proactive.SpanKind
import com.wangzan101.ultronpro.core.proactive.NoticeMessage
import com.wangzan101.ultronpro.core.proactive.NoticeRecord
import com.wangzan101.ultronpro.core.proactive.ObservedTopic
import com.wangzan101.ultronpro.core.proactive.TopicPool
import com.wangzan101.ultronpro.core.proactive.TriageConsent
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The "summary from the circular" movement, like [TriageRunner], ran on the [ProactiveRuntime] symbiosis, only alive while in custody ([watch]).
 *
 * Power saving: no timer, no polling. Only read it once when something happens ([evaluate]): the buffer changes (accept the next one), the lock screen status changes,
 * [TriageHooks.busy] has changed, and the switch / agrees that / budget / has changed. The "oldest 30 minutes past" is only seen at these times.
 * The request being sent while locked is cancelled, and that batch is still waiting to be summarized.
 * Only one batch is sent at a time, and there is only one App in a batch, with a maximum of 12 items. If it is not summarized (recorded as a failure), then it will stop for a while and then send the next batch. The more consecutive failures, the longer the pause will be.
 * ([LearnTuning.FAILURE_HOLD_MS]): Otherwise, if there is a problem with the model, the expired Apps will be sent out one after another and fail. After arriving, I waited for the next thing to happen before looking at it.
 * The batch itself: the models responded with errors, timed out, and the replies were incomprehensible, so they were discarded without retrying (the summary is originally to save statistics); the models were not connected at all (the models were only on the home network,
 * Keep it when people go out, etc., and then post it when you can get better. When the budget is used up: Stop quietly, keep the event, and no longer send it on the same day (recalculate only after changing the budget).
 * The log ([log]) only records the category and number of entries, not the notification text and topic name.
 *
 * The contact and relationship match the same request (when the contact can read it, the request says it can be given), no separate request will be sent. When using the results, click on this batch of events (the title is still there)
 * Calculate the identity, and then connect the topic; after that, the title and body will be cleared as usual.
 *
 * Switches and things that are stored: [on] is the switch, [digest] is the "summary of the news of the day." Turns off either, just stop receiving, stop sending and delete the notification
 * The items that have been summarized (topics, contacts, sentences summarized in sections, summarization at all levels) are retained and can be deleted by the user or deleted upon expiration. So there are several ways to clear, delete, and expire.
 * Do it when the switch is off, and it cannot be assumed that nothing is left.
 */
internal class LearnRunner(
    internal val hooks: TriageHooks,
    internal val on: () -> Boolean,
    internal val consent: () -> TriageConsent?,
    internal val budgetLimit: () -> Long,
    internal val language: () -> String,
    /**
     * This is a App that can be summarized as follows: checked, not banned in the "Appliced Access" page
     * Not to delete it (every App "not enough" when the list is not read), which is not cancelled by the user) -- delete the [forgetApps] roll call.
     */
    internal val eligible: (String) -> Boolean,
    /** and determine the common request slot (one request at a time); not one request is for yourself. */
    internal val slot: RequestSlot = RequestSlot(),
    /** The "sensitive inference" is on (default off) or off. */
    internal val sensitive: () -> Boolean,
    internal val store: TopicPoolStore,
    internal val contactStore: ContactPoolStore = NoContacts,
    internal val purges: LearnPurges = MemoryPurges(),
    /** The day's news is summarized (the "job can ask for notice" on the page) is open (defaultly): the original notice is posted in the log, the disk. */
    internal val digest: () -> Boolean = { false },
    internal val journalStore: NoticeJournalStore = NoJournal,
    internal val digestStore: DigestStore = NoDigest,
    /** App name (read from system): used in input summarized on the day so that the model says "in micro-mail". */
    internal val appLabel: (String) -> String = { it },
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val zone: () -> ZoneId = ZoneId::systemDefault,
    internal val log: (String) -> Unit = {},
) {
    internal val buffer = LearnBuffer()
    internal var pool: TopicPool? = null
    internal var contactPool: ContactPool? = null
    internal val feed = HashMap<String, LearnFeed>()
    internal var lastDistilledAtMs: Long? = null
    internal var budgetOutDay: Long? = null
    /** Several consecutive batches are not summarized, and when to stop accordingly (see [held]). */
    internal var failures = 0
    internal var holdUntilMs = 0L
    /** Complementary deletion that has been done in the memory but has not yet been saved (see [purge]): cross it out from the memory at the moment it is saved. */
    internal var topicPurgesApplied: Set<String> = emptySet()
    /** The IDs of the topics in the file (note them when they are read out and each time they are saved): the extra ones in the memory (the ones that have just been summarized and have not yet been saved) are not included. */
    internal var savedTopics: Set<String> = emptySet()
    internal var contactPurgesApplied: Set<String> = emptySet()
    internal var digestPurgesApplied: Set<String> = emptySet()
    internal var journalPurgesApplied: Set<String> = emptySet()
    /**
     * Summarize that the copy was not saved last time: the one in the memory is newer than the one in the file. Save it before sending a request for segmentation, day, week, and month summary.
     * It's not there yet — it's not there, it's just a one-time call from a white flower.
     */
    internal var digestUnsaved = false
    /** Notification log: read out when used for the first time ([loadedJournal]); [journalUnsaved] is the number of changes that have not yet been saved. */
    internal var journal: NoticeJournal? = null
    internal var journalUnsaved = 0
    /** Summarize and save sentences in sections: read them out when used for the first time ([loadedDigest]). */
    internal var digestPool: DigestPool? = null
    /** The batch of segmented summaries being sent is from which App (null if not being sent); shares [inFlight] with the batch summarizing topics, and only sends one at a time. */
    internal var notesApp: String? = null
    /** Which day is the current day summary being done (not being done as null); also occupies [inFlight]. */
    internal var dayInFlight: Long? = null
    /** The user ordered "summarized today" but not yet. */
    internal var todayWanted = false
    /** The daily summary of each day has been tried several times in this process (don’t keep trying if the reply cannot be read). */
    internal val dayTries = HashMap<Long, Int>()
    /**
     * The "To Now" piece failed several times in the process, and it was written: "No [dayTries]" -
     * Otherwise, I will not be able to read it even if I automatically do it several times today, and I will not try it tomorrow when it is time to do today’s complete portion, and the following days will also be waiting behind it.
     */
    internal val partialTries = HashMap<Long, Int>()
    internal val daysFlow = MutableStateFlow<List<DayDigest>>(emptyList())
    /** Summarize the current day for each day, with the new one first. */
    val digestDays: StateFlow<List<DayDigest>> = daysFlow.asStateFlow()
    /** Which week (month) is the week (month) summary being done (not being done is null); it also occupies [inFlight]. */
    internal var spanInFlight: Pair<SpanKind, Long>? = null
    /** The user ordered "a summary of this week's work to date" and has not done so. */
    internal var weekWanted = false
    internal var monthWanted = false
    /** Weekly and monthly summaries have been tried several times in this process. */
    internal val spanTries = HashMap<Pair<SpanKind, Long>, Int>()
    internal val weeksFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    internal val monthsFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    /** Weekly summary of each week, monthly summary of each month, newest first. */
    val digestWeeks: StateFlow<List<SpanDigest>> = weeksFlow.asStateFlow()
    val digestMonths: StateFlow<List<SpanDigest>> = monthsFlow.asStateFlow()
    internal val removedFlow = MutableStateFlow<Set<Pair<SpanKind, Long>>>(emptySet())
    /** Weekly (monthly) summary deleted by the user and no longer automatically performed. */
    val digestRemoved: StateFlow<Set<Pair<SpanKind, Long>>> = removedFlow.asStateFlow()
    internal val removedDaysFlow = MutableStateFlow<Set<Long>>(emptySet())
    /** Those days (epoch day) that have been deleted by the user: it will no longer be done automatically, it should be said so on the page. */
    val digestRemovedDays: StateFlow<Set<Long>> = removedDaysFlow.asStateFlow()
    internal val topicsBlockedFlow = MutableStateFlow(0)
    /** There are several topics that are no longer recorded after the user deletes them. */
    val topicsBlocked: StateFlow<Int> = topicsBlockedFlow.asStateFlow()
    internal val notesFlow = MutableStateFlow<List<DigestNote>>(emptyList())
    /** The post is part of a series of posts on the topic (the "message of the day" is closed and empty when it is not read). */
    val digestNotes: StateFlow<List<DigestNote>> = notesFlow.asStateFlow()
    internal var status = LearnStatus.Off

    internal val mutable = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = mutable.asStateFlow()
    internal val topicsFlow = MutableStateFlow<List<ObservedTopic>>(emptyList())
    /** The current appearance of the topic pool; it is empty before opening the page ([open]) or when it cannot be read. */
    val topics: StateFlow<List<ObservedTopic>> = topicsFlow.asStateFlow()
    internal val contactsFlow = MutableStateFlow(ContactsView())
    /** The current appearance of the contact; it is empty before opening the page or when it cannot be read. */
    val contactsView: StateFlow<ContactsView> = contactsFlow.asStateFlow()

    internal var host: CoroutineScope? = null
    internal var readLocked: () -> Boolean = { true }
    internal var inFlight: Job? = null

    internal val requestActive: Boolean get() = inFlight?.isActive == true

    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                inFlight?.cancel()
                inFlight = null
                slot.release(this@LearnRunner)
                slot.listen(this@LearnRunner) { evaluate() }
                // The last guard left "who's in the air" and cleared it: if he kept it, the other request would be taken as it was, and the request would be cancelled
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                buffer.abort()
                host = this
                this@LearnRunner.readLocked = readLocked
                launch { buffer.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                // Notifications when the log is uncertain: every lock, every time the lock is unlocked, the expired is deleted, the unstocked is stored (mostly the process is taken away by the system after the screen is locked)
                launch { locked.collect { tendJournal() } }
                launch { hooks.busy.collect { evaluate() } }
                awaitCancellation()
            }
        } finally {
            if (host === mine) {
                host = null
                inFlight = null
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                // No more guarding (turn off ULTRON-PRO): Save what is not in the log
                if (on() && digest()) saveJournal()
                buffer.abort()
                publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
                slot.unlisten(this)
                slot.release(this)
                slot.wakeOthers(this)
            }
        }
    }

    /**
     * One item has been received in the inbox (cleaned, filtered, and de-duplicated). The main switch is turned off and the App will not receive notifications when it is not summarized; it will not receive notifications when the user has not agreed to send notifications to the model——
     * Without consent, nothing will be saved for the summary, and the original text will not be placed on the disk (the main switch is on but no model is configured, waiting for user confirmation).
     * If you have agreed, but the service provider or model has changed and you are waiting for reconfirmation, you will still receive it: after confirmation, you will summarize it.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()) {
        if (!on() || consent() == null || !eligible(record.packageName)) return
        // The notification logs only contain those that were received and the "message of the day" is open
        if (digest()) record(record)
        if (buffer.capture(record, newMessages)) bump(record.packageName) { it.copy(captured = it.captured + 1) }
    }

    /**
     * This notification button is actually a status display that is repeatedly resent (navigation broadcast and the like, see [LiveUpdates]): it is received from [sinceMs] (this period of resending),
     * The ones that have not been summarized are removed, as are the ones in the original notice. The same key is not moving earlier -- many Apps are all sent with a notice key.
     */
    fun dropLive(key: String, packageName: String, sinceMs: Long) {
        // There may be several of these in the requests: the one that is writing a subsumed App, or the one that is summarizing the subject.
        // Cancel (as when a App was removed): Otherwise, the subject is left behind in the words they write.
        // The group that was cancelled and summarized returned to be summarized and removed from the bottom (or the blocking, or so forth, will be sent out again); the rest will be sent back as usual
        val stopped = notesApp == packageName || buffer.sending().any { it.key == key && it.postedAtMs >= sinceMs }
        if (stopped) stopRequest()
        buffer.forgetKey(key, sinceMs)
        if (on() && digest()) {
            // The message is written down as it was written by App. It is not read at this time, and it is not stored
            // Read it and do it -- otherwise they're not summarized, and the next segment is sent to the model
            val keyId = com.wangzan101.ultronpro.core.proactive.NoticeDedup.idOf(key)
            val mark = MARK_KEY + keyId + KEY_SINCE + sinceMs
            val j = loadedJournal()
            if (j == null) {
                purges.journalPurges = purges.journalPurges + mark
            } else if (j.removeKey(keyId, sinceMs, sinceMs + LIVE_WINDOW_MS)) {
                purges.journalPurges = purges.journalPurges + mark
                journalPurgesApplied = journalPurgesApplied + mark
                saveJournal()
            }
        }
        if (stopped && host != null) evaluate()
    }

    /** The "this notice key is off": "Hashi" is not the key, it's not the mark, it's not the null. */
    internal fun keyIn(mark: String): Pair<String, Long>? {
        if (!mark.startsWith(MARK_KEY)) return null
        val parts = mark.removePrefix(MARK_KEY).split(KEY_SINCE)
        val since = parts.getOrNull(1)?.toLongOrNull()
        return if (parts.size == 2 && parts[0].isNotEmpty() && since != null) parts[0] to since else null
    }

    /** Record in the notification log; save enough [JOURNAL_FLUSH_EVERY] segments if they are not saved (the process disappeared between two saves, and the maximum number of segments lost is this many, or after the last lock screen). */
    internal fun record(record: NoticeRecord) {
        val j = loadedJournal() ?: return
        val added = j.add(record)
        if (added == 0) return
        journalUnsaved += added
        if (journalUnsaved >= JOURNAL_FLUSH_EVERY) saveJournal() else publish(status)
    }

    /** The system says the notice was removed: click on, scratch off; "All clear" doesn't mean anything. It has been summed up and added to the subject it is. */
    fun removed(key: String, reason: Int) {
        val outcome = outcomeOf(reason)
        val late = buffer.outcome(key, outcome)
        if (late.isEmpty()) return
        val p = loadedPool() ?: return
        if (p.addOutcome(late, outcome, allowSensitive = sensitive())) save(p)
    }

    /**
     * The Apps are no longer summarized (the user has cancelled the ticking or is banned from "Application Access"): they have the original text of the notice, the sentence in the sub-section, and the text is not yet available
     * The main switch is also to be closed.
     * No name-calling, no "all that is not available": when reading the list of Apps, none of the Apps is enough, so that the remaining ones are completely erased.
     * Summarize what you cannot read at this time, write it down, and make up for it when you can read it. To be adjusted in the serial coroutine.
     */
    fun forgetApps(packages: Set<String>) {
        if (packages.isNotEmpty()) {
            if (on() && digest()) journalRemove(packages)
            // The sentence of the App that just disappeared is probably in the summary of the day (week, month): Cancel, then redo the rest
            digestRemove(packages, stopRequests = true)
        }
        poke()
    }

    /** The switch, consent, budget, and non-collected apps have been changed: the events of apps that are no longer collected are removed, and the requests that are being sent should be stopped and read again. To be adjusted in the serial coroutine. */
    fun poke() {
        val sending = buffer.sending().firstOrNull()?.packageName
        if (sending != null && (!on() || !eligible(sending))) stopRequest()
        notesApp?.let { if (!on() || !digest() || !eligible(it)) stopRequest() }
        if ((dayInFlight != null || spanInFlight != null) && (!on() || !digest())) stopRequest()
        buffer.purge(eligible)
        // The text of the notification: The switch or "message of the day" is closed and deleted as a whole. The sentences and levels of aggregation already summarized do not follow the switch;
        // Something that's stored in a App when it's not recapitulated is taken out of the forgetApps roll, and it's not stymied enough to delete it
        if (!on() || !digest()) dropJournal()
        if (host != null) evaluate() else publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    fun budgetChanged() {
        budgetOutDay = null
        poke()
    }

    /**
     * Turn off active capabilities: request cancellation, unprocessed events, notification original texts and counts are cleared. The summarized items (topics, contacts, sentences, summaries at all levels) will not move.
     * Deleted by the user themselves.
     */
    fun clear() {
        stopRequest()
        buffer.clear()
        dropJournal()
        todayWanted = false
        weekWanted = false
        monthWanted = false
        feed.clear()
        lastDistilledAtMs = null
        failures = 0
        holdUntilMs = 0L
        publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    // ---- Operations on the page (uploaded in the serial coroutine) ----

    /**
     * When opening the page: read out the topic pool and contacts and sort them out (throw away forgotten ones, remove links pointing to topics that have disappeared); save any changes.
     * The ones that stop after failure will no longer stop (the user is looking at this page, most likely because they have just changed the settings and want to see the results): if there is an expiration, try again, and if it fails again, it will continue to stretch.
     */
    fun open() {
        holdUntilMs = 0L
        val p = loadedPool()
        if (p != null) {
            val dropped = p.maintain(clock())
            if (dropped.isNotEmpty()) {
                buffer.forgetTopics(dropped)
                save(p)
            } else {
                topicsFlow.value = p.all()
        topicsBlockedFlow.value = p.blockedCount
            }
        }
        loadedContacts()?.let { c -> if (c.maintain(clock(), p?.all()?.map { it.id }?.toSet())) saveContacts(c) }
        // The summary of the maturity is deleted regardless of the switch
        freshDigest()
        // The text of the announcement is also read: "Embrace it" on the page lists the only original App that has not been summarized
        if (on() && digest()) loadedJournal()
        if (p == null) publish(LearnStatus.StoreUnavailable) else if (host != null) evaluate()
    }

    companion object {
        /** The one in which the deleter is written is a "sensitive class"; all those not starting with a colon are the name of the package (there are no colons in the bag). */
        const val PURGE_SENSITIVE = ":sensitive"
        /** Remembered single deletion: followed by the number (topic, contact, one-sentence summary) or the epoch day (the starting day of the summary of a certain day, a certain week, a certain month). */
        /** The "all clear" is: the whole piece is not deleted (not stored, not the file), and the whole thing is cleared when it can be read. */
        internal const val MARK_ALL = ":all"
        internal const val MARK_TOPIC = ":topic:"
        internal const val MARK_CONTACT = ":contact:"
        /** The original text of the notification: the paragraphs of a certain notification key and a certain period. Followed by the hash of the key, [KEY_SINCE], since (milliseconds). */
        internal const val MARK_KEY = ":key:"
        internal const val KEY_SINCE = "@"
        /** How long is that period: the window to look back when the recognition status is displayed. */
        internal const val LIVE_WINDOW_MS = com.wangzan101.ultronpro.core.proactive.LiveUpdates.WINDOW_MS
        /** A merge: followed by the merged topic id, [MERGE_INTO], and the merged topic id. Both the topic and the contact person can be remembered. */
        internal const val MARK_MERGE = ":merge:"
        internal const val MERGE_INTO = ">"
        internal const val MARK_NOTE = ":note:"
        internal const val MARK_DAY = ":day:"
        internal const val MARK_WEEK = ":week:"
        internal const val MARK_MONTH = ":month:"

        /** Used when the contact is not remembered (tested, or not given a storage location): it is always empty when read, and it is not retained even if it is saved. */
        internal object NoContacts : ContactPoolStore {
            override fun load() = ContactPoolData()
            override fun save(data: ContactPoolData) {}
            override fun dropBroken() {}
            override fun wipe() {}
        }

        /** A maximum of a few topics and contacts can be placed in the paragraph that brings in the task (choose according to strength; there is a token upper limit for the entire paragraph). */
        /** The most important thing is to write down the "no summap" weeks (month) at a time, and to write them right. */
        internal const val AUTO_SPANS_MAX = 64

        /** If the notification log has been saved for so many segments, it will be saved once. */
        const val JOURNAL_FLUSH_EVERY = 20

        /** Do not store the current day's message in summary (test, or not given to the repository). */
        internal object NoDigest : DigestStore {
            override fun load() = DigestData()
            override fun save(data: DigestData) {}
            override fun wipe() {}
        }

        /** Used when the notification log is not saved (testing, or no storage location is provided). */
        internal object NoJournal : NoticeJournalStore {
            override fun load(): NoticeJournalData? = null
            override fun save(data: NoticeJournalData) {}
            override fun wipe() {}
        }

        /** Only remembered in memory (for testing; officially [ProactivePrefs]). */
        internal class MemoryPurges : LearnPurges {
            override var topicPurges: Set<String> = emptySet()
            override var contactPurges: Set<String> = emptySet()
            override var digestPurges: Set<String> = emptySet()
            override var journalPurges: Set<String> = emptySet()
        }

        /** The reason for the system's removal is what the user did. Clicking and cutting alone is the calculation; "All clear" and nothing else. */
        fun outcomeOf(reason: Int): LearnOutcome = when (reason) {
            NotificationListenerService.REASON_CLICK -> LearnOutcome.Opened
            NotificationListenerService.REASON_CANCEL -> LearnOutcome.Dismissed
            else -> LearnOutcome.None
        }
    }
}
