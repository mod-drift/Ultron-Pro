package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.ContactDrop
import com.wangzan101.ultronpro.core.proactive.ContactPoolData
import com.wangzan101.ultronpro.core.proactive.DigestData
import com.wangzan101.ultronpro.core.proactive.LearnDrop
import com.wangzan101.ultronpro.core.proactive.LearnTuning
import com.wangzan101.ultronpro.core.proactive.NoticeEntry
import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeJournalData
import com.wangzan101.ultronpro.core.proactive.ObservedContact
import com.wangzan101.ultronpro.core.proactive.TopicPoolData

enum class LearnStatus {
    Off,
    /** Summary is open, but the initiative is not guarded. */
    Paused,
    NoModel,
    NeedsConsent,
    Locked,
    /** There are tasks running, waiting for them to end. */
    Busy,
    BudgetUsedUp,
    /** If the topic pool can't be read (like the key database being temporarily unavailable), don't send it, try again next time something happens. */
    StoreUnavailable,
    /** Some need to be summarized, but no app has expired yet; Or the previous batch was not summarized and is currently at a standstill (see [LearnTuning.FAILURE_HOLD_MS]). */
    Waiting,
    Sending,
    Idle,
}

/**
 * The count of an app (only in memory, containing no content): how many items were accepted, how many were summarized, how many batches were issued, how many failed batches, how many were admitted, and how many were lost based on reason;
 * Contacts categorized and recognized a few, and lost a few according to reason (counting separately from the topic).
 */
data class LearnFeed(
    val captured: Int = 0,
    val distilled: Int = 0,
    val batches: Int = 0,
    val failed: Int = 0,
    val accepted: Int = 0,
    val dropped: Map<LearnDrop, Int> = emptyMap(),
    val contactsAccepted: Int = 0,
    val contactDropped: Map<ContactDrop, Int> = emptyMap(),
) {
    val droppedTotal: Int get() = dropped.values.sum()
    val contactDroppedTotal: Int get() = contactDropped.values.sum()
}

/** The contact page looks like: who they are, and how many are in the "No longer recorded" section (only the number of contacts). */
data class ContactsView(val contacts: List<ObservedContact> = emptyList(), val blocked: Int = 0)

data class LearnState(
    val status: LearnStatus = LearnStatus.Off,
    val buffered: Int = 0,
    val pending: Int = 0,
    val lastDistilledAtMs: Long? = null,
    val feed: Map<String, LearnFeed> = emptyMap(),
    /** The notification log now retains several original text paragraphs ('Summary of Daily News' is 0 when closed). */
    val journal: Int = 0,
    /** The original text of the saved notifications is from which apps (only the package name): Apps that haven't been summarized yet should also be able to be cleared individually, see "Clear from it." */
    val journalApps: Set<String> = emptySet(),
)

/** On the page, click on a sentence to summarize the sentences in sections and see which notices are written according to ([LearnRunner.rawFor]). */
sealed interface RawNotices {
    /** The remaining sections (maybe none at all: either past the retention period or erased). */
    data class Found(val entries: List<NoticeEntry>) : RawNotices
    /** Main switch or "Daily News Summary" turned off: the original notification text will be deleted at that time. */
    data object Off : RawNotices
    /** At this point, it can't be read (storage, 'app access' can't be read). */
    data object Unavailable : RawNotices
}

/**
 * Where to place the topic pool and how to read and write: Officially use [TopicPoolFile], tested in memory. Errors in read, write, and delete are all thrown and caught by [LearnRunner].
 */
interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    /** Delete old files saved when unreadable: If the user deletes something, the invisible copies may still exist. */
    fun dropBroken()
    /** Delete entire files (documents, temporary files, old files saved separately): Even if you can't read "Clear All," you can still clear them. */
    fun wipe()
}

/**
 * Where to place contacts and how to read and write: Formally use [ContactPoolFile]. Separate from topic pools: contacts can't read it without delaying topic summarization,
 * Actions on contacts on the page don't have to wait for the topic pool. Conversely, if not true: if the topic pool cannot be read, the batch will not be published (the contact is linked to the same request).
 */
interface ContactPoolStore {
    fun load(): ContactPoolData
    fun save(data: ContactPoolData)
    /** and [TopicPoolStore.dropBroken]. */
    fun dropBroken()
    /** and [TopicPoolStore.wipe]. */
    fun wipe()
}

/**
 * Where to place the notification log (original text of the notice, see [NoticeJournal]): Formally use [NoticeJournalFile]. Reads as null; Errors in read, write, and delete are all thrown and caught by [LearnRunner].
 */
interface NoticeJournalStore {
    fun load(): NoticeJournalData?
    fun save(data: NoticeJournalData)
    /** Delete the entire one; If you can't read it, you can also delete it. */
    fun wipe()
}

/** Where to put the sentences accumulated in the day's news summary: formally use [DigestFile]. Reading it is not empty; Errors in read, write, and delete are all thrown and caught by [LearnRunner]. */
interface DigestStore {
    fun load(): DigestData
    fun save(data: DigestData)
    /** Delete the entire one; If you can't read it, you can also delete it. */
    fun wipe()
}

/**
 * Deletion of unfinished entries: Users want to delete (disable "Sensitive Inference" and delete, clear out a specific app, delete a single topic or contact, a sentence, or a summary of a certain day, week, or month),
 * At that time, I couldn't read that copy, or I deleted it but didn't save it. Write it down: when you can read it, redo it the next time you start it, and only cross it out after saving it.
 * If you don't remember it, you delete it but don't save it, the process disappears again, the files are still old, and the deleted items will come back the next time you start up.
 *
 * Formally use [ProactivePrefs] (remember even if the process is gone). Inside are the package name (which removes this app) and a colon starting with a symbol (the package name does not contain a colon):
 * [LearnRunner.PURGE_SENSITIVE], as well as those that were simply deleted (only number, date, no content; The numbering of topics and sentences is random,
 * Contacts are hashes calculated from the app and session name—preferred files are not encrypted and will stay in there for a while before being saved). Writing this is doing your best:
 * If you can't write to the storage disk, it's probably full, and at that time, preferences probably won't be able to write as well.
 *
 * The topic and contact files are arranged in the order they were recorded (the order of the set's traversal is the order). When re-editing, follow this order: under the same topic name,
 * "Delete" and "merge with another" are later calculations, and the merge target must exist before the merge step. Implementation should store both sequences together.
 */
interface LearnPurges {
    /** If you haven't settled on the topic pool yet, note the order of your entries. */
    var topicPurges: Set<String>
    /** If the contact hasn't placed a deal yet, click the order of the entries. */
    var contactPurges: Set<String>

    /**
     * The same mark should be marked at the end of both the topic and contact (both copies must be changed when merging at once). Official implementation ([ProactivePrefs]) One-time order:
     * If you write in two separate sessions, the intermediate process is missing and only half is recorded; when reworking, the topic merges and the contact link doesn't keep up.
     * The default usage here is divided into two sets (contact the person first), only for substitutes in testing.
     */
    fun addToTopicsAndContacts(mark: String) {
        contactPurges = contactPurges - mark + mark
        topicPurges = topicPurges - mark + mark
    }
    /** Sentences with segmented summaries and those not yet settled in various levels of summarization. */
    var digestPurges: Set<String>
    /** For notifications not yet in the original text: remove the entire original app package name and the "segments of a certain notification key or sequence" (only the key's hash and time). */
    var journalPurges: Set<String>
}
