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
    /** Induction is on, but the active ability is not guarding. */
    Paused,
    NoModel,
    NeedsConsent,
    Locked,
    /** There is a task running, wait for it to end. */
    Busy,
    BudgetUsedUp,
    /** The topic pool cannot be read (the keystore is temporarily unavailable, etc.): Do not send, wait until something happens next time and try again. */
    StoreUnavailable,
    /** To be summarized, but no App has expired yet; or the previous batch has not been summarized and is parked (see [LearnTuning.FAILURE_HOLD_MS]). */
    Waiting,
    Sending,
    Idle,
}

/**
 * The count of an App (only in memory, without any content): how many items were accepted, how many items were summarized, how many batches were sent, how many batches failed, how many items were recognized, and how many items were lost based on reasons;
 * How many contacts are recognized and how many are lost according to reasons (calculated separately from topics).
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

/** Contacts give the page the image: who is there, and there are several (only a few) in the "No more" page. */
data class ContactsView(val contacts: List<ObservedContact> = emptyList(), val blocked: Int = 0)

data class LearnState(
    val status: LearnStatus = LearnStatus.Off,
    val buffered: Int = 0,
    val pending: Int = 0,
    val lastDistilledAtMs: Long? = null,
    val feed: Map<String, LearnFeed> = emptyMap(),
    /** The notification log now contains several paragraphs of the notification (0 when "the message is summarized" closed). */
    val journal: Int = 0,
    /** The original text of the notice is from App (only the name of the package): the App that has not yet been summed up must be removed by itself, see "Embrace from it". */
    val journalApps: Set<String> = emptySet(),
)

/** Click on a segmented summary on the page to see which instructions it is written according to ([LearnRunner.rawFor]). */
sealed interface RawNotices {
    /** The few paragraphs that still exist (maybe there is no paragraph at all: the retention period has passed, or it has been cleared). */
    data class Found(val entries: List<NoticeEntry>) : RawNotices
    /** The switch or "message of the day" is closed: the original notice was deleted. */
    data object Off : RawNotices
    /** The blogger says that the government is not going to read it at this time (storage, application access). */
    data object Unavailable : RawNotices
}

/**
 * Where to place the topic pool and how to read and write it: officially use [TopicPoolFile] and test it in memory. Reading, writing, and deletion errors are all thrown and caught by [LearnRunner].
 */
interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    /** Delete old files that were saved when they cannot be read: if the user deletes something, there may still be copies in the invisible copies. */
    fun dropBroken()
    /** The whole text was deleted (document, temporary, old files that were saved) and could not be read when it was empty. */
    fun wipe()
}

/**
 * Where to put contacts and how to read and write them: Officially use [ContactPoolFile]. Separate from the topic pool: if the contact cannot be read, it will not delay the summary of topics.
 * There is no need to wait for the topic pool to operate on contacts on the page. The converse is not true: this batch will not be sent when the topic pool cannot be read (the contacts are based on the same request).
 */
interface ContactPoolStore {
    fun load(): ContactPoolData
    fun save(data: ContactPoolData)
    /** Same as [TopicPoolStore.dropBroken]. */
    fun dropBroken()
    /** Same as [TopicPoolStore.wipe]. */
    fun wipe()
}

/**
 * Where to put the notification log (original text of the notification, see [NoticeJournal]): Officially use [NoticeJournalFile]. If it is read out, it is not null; errors in reading, writing, and deletion are all thrown and caught by [LearnRunner].
 */
interface NoticeJournalStore {
    fun load(): NoticeJournalData?
    fun save(data: NoticeJournalData)
    /** Delete the entire copy; it can also be deleted even if it cannot be read. */
    fun wipe()
}

/** Where to put the sentences collected by summarizing the news of the day: officially use [DigestFile]. None of them are empty when read; errors in reading, writing, and deletion are all thrown and caught by [LearnRunner]. */
interface DigestStore {
    fun load(): DigestData
    fun save(data: DigestData)
    /** Delete the entire copy; it can also be deleted even if it cannot be read. */
    fun wipe()
}

/**
 * The deletions that have not yet been set down: the user will delete them (closure the "sensitive inference" and delete them, remove a single subject or contact person from a App, one sentence, a summary of a particular week or another)
 * At that time, the copy could not be read, or it was deleted but not saved. Write it down: when you can read it, do it again when you start it next time, and then cross it out after saving it.
 * If you do not remember, you're missing the file, you're missing the process, you're still old in the document, and you're coming back with the deleted thing next time.
 *
 * Officially use [ProactivePrefs] (the process is still remembered even if the process is gone). Inside is the package name (to clear this App), and a symbol starting with a colon (there will be no colon in the package name):
 * [LearnRunner.PURGE_SENSITIVE], and those that are simply deleted (only numbers, days, no content; the numbers of topics and sentences are random,
 *Contacts are hashes calculated from app and session names - the preference file is not encrypted and this item will sit there for a while before being saved). Remember this as your best effort:
 * If the save disk cannot be written, it is probably because the storage is full, and then the preferences may not be written.
 *
 * The two copies of topics and contacts are arranged in the order they are written down (the order of traversing the collection is the order). When making up, do it in this order: with the same topic name,
 * The goal of the merger must be to be achieved before the step of the merger exists. This is to be achieved by saving it together.
 */
interface LearnPurges {
    /** For topics that have not yet been placed in the topic pool, please follow the order noted. */
    var topicPurges: Set<String>
    /** For contacts that have not yet been placed, follow the order noted down. */
    var contactPurges: Set<String>

    /**
     * The same mark is recorded at the end of both the topic and the contact (both copies must be changed once merged). Formal implementation ([ProactivePrefs]) once placed:
     * If you write it in two parts, only half of it will be recorded if there is no progress in the middle. When you make up for it, the topics will be merged and the links in the contacts will not be kept up.
     * The default writing method here is divided into two times (contact the person first), and is only used for avatars in tests.
     */
    fun addToTopicsAndContacts(mark: String) {
        contactPurges = contactPurges - mark + mark
        topicPurges = topicPurges - mark + mark
    }
    /** Sentences for segmented summarization and summarization at all levels that have not yet been finalized. */
    var digestPurges: Set<String>
    /** The notification is not yet available: the App package name, and the symbol "the number of segments of a certain notice key" (Hashi and time only). */
    var journalPurges: Set<String>
}
