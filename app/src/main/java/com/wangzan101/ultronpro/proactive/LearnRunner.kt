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
 * The "summary from notification" scheduling runs on the [[1]]] serial coroutine, just like [TriageRunner], and only survives during the guard period ([watch]).
 *
 * Power saving: No timers, no polling. Only check once when something happens ([evaluate]): buffer changed (next post), lock screen status changed,
 * [TriageHooks.busy] has changed, and the apps for toggling/consent/budgeting/non-aggregation have changed ([[poke]). "The oldest one is 30 minutes old" is only seen during these times.
 * Requests sent while locked were canceled, and the batch remained unchanged to be summarized.
 * Only one batch is sent at a time, with only one app and a maximum of 12 messages per batch. If you don't summarize it as (recording one failure), then pause for a while and then release the next batch, the more consecutive failures you have, the longer you stop
 * ([LearnTuning.FAILURE_HOLD_MS]): Otherwise, if the model fails, expiring apps will be sent out in batches one after another and fail. When the time arrives, I wait until the next event happens before watching.
 * That batch itself: if the model returns errors, times out, or replies that are unreadable, discard them and don't retry (summarizing is essentially a collection of statistics); I never connected to the model at all (the model was only on the home network,
 * "People have gone out, etc.") keep it and wait until it connects before sending it. Budget Exhausted: Quietly stop, events are kept, no more issued on the same day (only recalculated after budget changes).
 * Logs ([log]) only record the category and number of entries, not the notification text or topic name.
 *
 * The contact and relationship make the same request (if the contact can read it, the request says it can be given), and no separate requests are sent. When using the results, click on this batch of events (title still intact)
 * Calculate your identity, then connect the topic; After that, the title and body were cleared as usual.
 *
 * Switches and stored items: [on] is the main switch, [digest] is the "daily message summary." Turning off any of these means stopping the receipt or sending and deleting the original notice;
 * Summarized items (topics, contacts, sentences summarized by sections, summaries at various levels) are kept, deleted by the user themselves or deleted by the deadline. So the paths of clearing, deleting, and expiring are the main paths
 * Do the same when the switch is off; you can't assume "nothing is stored when it's closed."
 */
internal class LearnRunner(
    internal val hooks: TriageHooks,
    internal val on: () -> Boolean,
    internal val consent: () -> TriageConsent?,
    internal val budgetLimit: () -> Long,
    internal val language: () -> String,
    /**
     * Can this app now be summarized as: checked or not disabled in "App Access"? It is only used to decide whether to accept or send it;
     * Don't use it to delete stored items (if the list can't be read and every app is "not qualified," that's not canceled by the user)—deletion is done by [forgetApps] by name.
     */
    internal val eligible: (String) -> Boolean,
    /** and determination share request bits (sending only one backend request at a time); If you don't give it, you're the one yourself. */
    internal val slot: RequestSlot = RequestSlot(),
    /** "Sensitive Inference" enabled or not (default off). */
    internal val sensitive: () -> Boolean,
    internal val store: TopicPoolStore,
    internal val contactStore: ContactPoolStore = NoContacts,
    internal val purges: LearnPurges = MemoryPurges(),
    /** "Daily Message Summary" (called "Ask Notifications in Tasks" on the page) is enabled (default enabled): Only when enabled will the original notification text be recorded in the log and saved. */
    internal val digest: () -> Boolean = { false },
    internal val journalStore: NoticeJournalStore = NoJournal,
    internal val digestStore: DigestStore = NoDigest,
    /** App name (read from the system by package name): used in the day's summaries so the model says "in WeChat." */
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
    /** Several batches were not summarized in succession, and when did it stop because of this (see [held]). */
    internal var failures = 0
    internal var holdUntilMs = 0L
    /** Additions and deletions that have already been deleted in memory but not yet saved (see [purge]): Cross out the saved items from the memorization at the moment of the save. */
    internal var topicPurgesApplied: Set<String> = emptySet()
    /** The IDs of topics in the file (noted when reading and saving each time): extra ones in memory (just summarized but not yet saved) are not included. */
    internal var savedTopics: Set<String> = emptySet()
    internal var contactPurgesApplied: Set<String> = emptySet()
    internal var digestPurgesApplied: Set<String> = emptySet()
    internal var journalPurgesApplied: Set<String> = emptySet()
    /**
     * Summarizing the last missed save: what's in memory is newer than in the file. Before submitting requests for segments, daily summaries, weekly, or monthly summaries, save it first,
     * If you can't save it yet, don't send it—but if you can't keep it, sending it is just a wasted model call.
     */
    internal var digestUnsaved = false
    /** Notification log: Read out the first time you use it ([loadedJournal]); [journalUnsaved] is the number of changes that have not yet been saved. */
    internal var journal: NoticeJournal? = null
    internal var journalUnsaved = 0
    /** Summarize the accumulated sentences in segments: read them out the first time you use them ([loadedDigest]). */
    internal var digestPool: DigestPool? = null
    /** Which app is the batch of segments being released (not null); Shared with the batch summarizing topics [inFlight], only one post at a time. */
    internal var notesApp: String? = null
    /** The summary of the day being done is for which day (not null); Also occupies [inFlight]. */
    internal var dayInFlight: Long? = null
    /** The user clicked "Summary of Today to Present," but hadn't done it yet. */
    internal var todayWanted = false
    /** I've tried summarizing the daily summaries of each day several times in this process (replying that I don't always try when I don't understand the reading). */
    internal val dayTries = HashMap<Long, Int>()
    /**
     * The "up to now" version (automated, user-clicked) has failed several times in this process. Note: It cannot be counted as [dayTries]—
     * Otherwise, if you can't understand the automatic one done several times today, you won't try the complete one tomorrow, and the days to come will wait for it too.
     */
    internal val partialTries = HashMap<Long, Int>()
    internal val daysFlow = MutableStateFlow<List<DayDigest>>(emptyList())
    /** Summary of the day for each day, with new ones coming first. */
    val digestDays: StateFlow<List<DayDigest>> = daysFlow.asStateFlow()
    /** The weekly (month) summary being done is for which week (month) (not null); Also occupies [inFlight]. */
    internal var spanInFlight: Pair<SpanKind, Long>? = null
    /** The user clicked "Summary of this week (this month) up to now," but hasn't done it yet. */
    internal var weekWanted = false
    internal var monthWanted = false
    /** Weekly and monthly summaries have already been attempted several times in this process. */
    internal val spanTries = HashMap<Pair<SpanKind, Long>, Int>()
    internal val weeksFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    internal val monthsFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    /** Weekly summaries for each week, monthly summaries for each month, with new ones coming first. */
    val digestWeeks: StateFlow<List<SpanDigest>> = weeksFlow.asStateFlow()
    val digestMonths: StateFlow<List<SpanDigest>> = monthsFlow.asStateFlow()
    internal val removedFlow = MutableStateFlow<Set<Pair<SpanKind, Long>>>(emptySet())
    /** Weekly (monthly) summary of deleted by users and no longer automated. */
    val digestRemoved: StateFlow<Set<Pair<SpanKind, Long>>> = removedFlow.asStateFlow()
    internal val removedDaysFlow = MutableStateFlow<Set<Long>>(emptySet())
    /** The days summarized by the user for that day (epoch days): will no longer be automated, as stated on the page. */
    val digestRemovedDays: StateFlow<Set<Long>> = removedDaysFlow.asStateFlow()
    internal val topicsBlockedFlow = MutableStateFlow(0)
    /** There are several topics that users delete and no longer record. */
    val topicsBlocked: StateFlow<Int> = topicsBlockedFlow.asStateFlow()
    internal val notesFlow = MutableStateFlow<List<DigestNote>>(emptyList())
    /** Accumulated paragraph summaries (the "Daily News Summary" is closed and empty before being read). */
    val digestNotes: StateFlow<List<DigestNote>> = notesFlow.asStateFlow()
    internal var status = LearnStatus.Off

    internal val mutable = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = mutable.asStateFlow()
    internal val topicsFlow = MutableStateFlow<List<ObservedTopic>>(emptyList())
    /** The current state of the topic pool; Before opening the page ([open]) or when it cannot be read, it is empty. */
    val topics: StateFlow<List<ObservedTopic>> = topicsFlow.asStateFlow()
    internal val contactsFlow = MutableStateFlow(ContactsView())
    /** The contact person's current appearance; The page is empty before opening or when it cannot be read. */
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
                // The 'whose it was sent from' left by the guard last time is also cleared: if you keep it, other requests sent this time will be treated as theirs and mistakenly canceled
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                buffer.abort()
                host = this
                this@LearnRunner.readLocked = readLocked
                launch { buffer.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                // Notification logs are irregular: each time you lock or unlock, delete expired ones and save unsaved ones (most processes are taken by the system after locking).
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
                // No longer guarding (disable ULTRON-PRO): Save what wasn't saved in the log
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
     * The inbox received one (already cleaned, sieved, and overweighted). Main switch is off, and this app doesn't collect when it doesn't summarize; If the user hasn't agreed to send notifications to the model, it won't be accepted—
     * If you don't agree, don't collect anything for summarization, and don't buy the original text (main switch is on but no model is provided, waiting for user confirmation).
     * If you have agreed but only the service provider or model has changed and are waiting for reconfirmation, accept as usual: after confirmation, continue summarizing.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()) {
        if (!on() || consent() == null || !eligible(record.packageName)) return
        // The notification log only collects the summaries and the "daily message summary" must be enabled
        if (digest()) record(record)
        if (buffer.capture(record, newMessages)) bump(record.packageName) { it.copy(captured = it.captured + 1) }
    }

    /**
     * This notification key is actually a repeatedly resent status display (like navigation broadcasts, see [LiveUpdates]): it starts from [sinceMs] (this batch of reposts) and is received.
     * Remove the items that haven't been summarized yet, and also remove those from the original notice. Earlier immobility on the same key — many apps share a notification button for all push notifications.
     */
    fun dropLive(key: String, packageName: String, sinceMs: Long) {
        // Among the requests on the road, there might be a few items: the batch currently writing segment summaries for this app, or the batch summarizing topics, and the events in this key cluster.
        // Cancel (same as when deleting an app): Otherwise, reply, save the sentences and topics you wrote based on them.
        // The batch of topics that were canceled and summarized will be returned to pending induction, and removed below (otherwise, if you cancel the lock screen again, they will be sent out again); The rest will be sent as usual
        val stopped = notesApp == packageName || buffer.sending().any { it.key == key && it.postedAtMs >= sinceMs }
        if (stopped) stopRequest()
        buffer.forgetKey(key, sinceMs)
        if (on() && digest()) {
            // In the original notification: Just like deleting via the app, note it down first (see [LearnPurges.journalPurges]). If you can't read it now, or if you don't save it,
            // Supplement when you can read it—otherwise, they haven't been summarized yet, and the next segmental summation will be sent to the model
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

    /** Remember to remove this notification button during this period: the key's hash, from when it started; If this kind of notation is not used and the writing is incorrect, it is null. */
    internal fun keyIn(mark: String): Pair<String, Long>? {
        if (!mark.startsWith(MARK_KEY)) return null
        val parts = mark.removePrefix(MARK_KEY).split(KEY_SINCE)
        val since = parts.getOrNull(1)?.toLongOrNull()
        return if (parts.size == 2 && parts[0].isNotEmpty() && since != null) parts[0] to since else null
    }

    /** Entry notification log; Save all the [JOURNAL_FLUSH_EVERY] segments that haven't been saved at once (processes lose between two saves, at most this many segments or after the last lock screen). */
    internal fun record(record: NoticeRecord) {
        val j = loadedJournal() ?: return
        val added = j.add(record)
        if (added == 0) return
        journalUnsaved += added
        if (journalUnsaved >= JOURNAL_FLUSH_EVERY) saveJournal() else publish(status)
    }

    /** The system said this notification had been removed: click it, cross it off, and record it; "Wipe it all" doesn't mean anything. What has already been summarized is supplemented by the topic it belongs to. */
    fun removed(key: String, reason: Int) {
        val outcome = outcomeOf(reason)
        val late = buffer.outcome(key, outcome)
        if (late.isEmpty()) return
        val p = loadedPool() ?: return
        if (p.addOutcome(late, outcome, allowSensitive = sensitive())) save(p)
    }

    /**
     * These apps no longer summarize (users uncheck or disable them in "App Access"): they retain the original notification text and paragraph summary sentences,
     * and in the various levels of induction, sentences based on them are removed; Topics and contacts remain unchanged (delete "clear from it"). Do the same when the main switch is off.
     * Delete by naming names, but don't click 'Delete all apps that don't meet the criteria': If you can't read the list of apps you read, and none of them are qualified, you'll delete everything you've saved.
     * Summarize what you can't read at this time, write it down, and make it up when you can. Adjust the serial coroutine upward.
     */
    fun forgetApps(packages: Set<String>) {
        if (packages.isNotEmpty()) {
            if (on() && digest()) journalRemove(packages)
            // The summary for the day (week, month) of the current work might include the sentence for the app you just removed: cancel, then redo the remaining parts
            digestRemove(packages, stopRequests = true)
        }
        poke()
    }

    /** Apps that toggle off, agree, budget, and don't summarize have changed: Events for apps you no longer accept have been removed, requests that need to be stopped are stopped, and you can review them again. Adjust the serial coroutine upward. */
    fun poke() {
        val sending = buffer.sending().firstOrNull()?.packageName
        if (sending != null && (!on() || !eligible(sending))) stopRequest()
        notesApp?.let { if (!on() || !digest() || !eligible(it)) stopRequest() }
        if ((dayInFlight != null || spanInFlight != null) && (!on() || !digest())) stopRequest()
        buffer.purge(eligible)
        // Original notice: If the main switch or 'Daily News Summary' is turned off, the entire document will be deleted. Sentences and summaries that have already been summarized should not be deleted with the switch;
        // When an app no longer summarizes, its stored content is removed by forgetApps by name, not deleted based on whether it is sufficient or not
        if (!on() || !digest()) dropJournal()
        if (host != null) evaluate() else publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    fun budgetChanged() {
        budgetOutDay = null
        poke()
    }

    /**
     * Disable proactive capabilities: request cancellation, clear unresolved events, original notifications, and counts. Things that have already been summarized (topics, contacts, sentences, summaries at various levels) remain unchanged,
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

    // ---- Operations on the page (upscaling serial coroutines) ----

    /**
     * When opening the page: read out the topic pool and contacts and organize them (discard forgotten ones, remove links pointing to lost topics); If there are any changes, they are preserved.
     * If it fails, it won't stop again (users reading this page probably just changed settings to see the result): if there is an expiration date, try again; if it fails again, it will continue to lengthen.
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
        // Summary of expired items, delete them regardless of whether the switch is on or off (if it's closed, items are still retained, and the expiration date is calculated).
        freshDigest()
        // Read the original notification text aloud: On the page, the "Clear from it" section should list apps that only have the original text and have not yet summarized the content (it hasn't been read while on guard)
        if (on() && digest()) loadedJournal()
        if (p == null) publish(LearnStatus.StoreUnavailable) else if (host != null) evaluate()
    }

    companion object {
        /** Remember the item indicating "sensitive class" in the deletion section; Packages that do not start with a colon are package names (there is no colon in the package name). */
        const val PURGE_SENSITIVE = ":sensitive"
        /** Recorded single deletions: followed by numbers (topic, contact, summary in one sentence) or epoch day (the starting day of a day, week, or month summary). */
        /** Remembered "Clear": The entire document was not deleted (couldn't be saved, files couldn't be deleted), and when it was readable, it cleared everything inside. */
        internal const val MARK_ALL = ":all"
        internal const val MARK_TOPIC = ":topic:"
        internal const val MARK_CONTACT = ":contact:"
        /** In the original notification text: the segments of a certain notification key and a certain sequence. After that are the key's hash, [KEY_SINCE], and when (milliseconds). */
        internal const val MARK_KEY = ":key:"
        internal const val KEY_SINCE = "@"
        /** How long was that period: the window when the status was displayed and looked back. */
        internal const val LIVE_WINDOW_MS = com.wangzan101.ultronpro.core.proactive.LiveUpdates.WINDOW_MS
        /** Merge once: followed by the merged topic ID, [MERGE_INTO], and the merged topic ID. You might remember both the topic and contacts. */
        internal const val MARK_MERGE = ":merge:"
        internal const val MERGE_INTO = ">"
        internal const val MARK_NOTE = ":note:"
        internal const val MARK_DAY = ":day:"
        internal const val MARK_WEEK = ":week:"
        internal const val MARK_MONTH = ":month:"

        /** Used when not remembering contacts (for testing or not providing a storage location): always empty when read, but not kept after storage. */
        internal object NoContacts : ContactPoolStore {
            override fun load() = ContactPoolData()
            override fun save(data: ContactPoolData) {}
            override fun dropBroken() {}
            override fun wipe() {}
        }

        /** In the section where you bring it into the task, you can put up as many topics and contacts as possible (choose by strength; There is also a token cap for the entire segment). */
        /** At most, you can record several "unsummarized" weekly (month) summaries at once (to prevent mistakes and mistranslation issues). */
        internal const val AUTO_SPANS_MAX = 64

        /** Notice logs accumulate enough segments; if you don't save anything, save it once. */
        const val JOURNAL_FLUSH_EVERY = 20

        /** Not used for summarizing daily messages (for testing or not providing a storage location). */
        internal object NoDigest : DigestStore {
            override fun load() = DigestData()
            override fun save(data: DigestData) {}
            override fun wipe() {}
        }

        /** Used when notification logs are not saved (testing, or not provided to storage locations). */
        internal object NoJournal : NoticeJournalStore {
            override fun load(): NoticeJournalData? = null
            override fun save(data: NoticeJournalData) {}
            override fun wipe() {}
        }

        /** Only stored in memory (for testing; The official one is [ProactivePrefs]). */
        internal class MemoryPurges : LearnPurges {
            override var topicPurges: Set<String> = emptySet()
            override var contactPurges: Set<String> = emptySet()
            override var digestPurges: Set<String> = emptySet()
            override var journalPurges: Set<String> = emptySet()
        }

        /** Reason for system removal → What the user did. Click and check separately to count; "Wipe it all" and nothing else means much. */
        fun outcomeOf(reason: Int): LearnOutcome = when (reason) {
            NotificationListenerService.REASON_CLICK -> LearnOutcome.Opened
            NotificationListenerService.REASON_CANCEL -> LearnOutcome.Dismissed
            else -> LearnOutcome.None
        }
    }
}
