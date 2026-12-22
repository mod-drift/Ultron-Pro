package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.DigestNote
import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeView
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.LIVE_WINDOW_MS

// Learning: Notification of log reading and writing and observed raw data
/** If it is not read out, read it once (if there is no file, it will be remembered from now on); if it cannot be read out (the keystore is temporarily unavailable, IO), it will be null. Try again next time. During this period, it will not be remembered or saved. */
internal fun LearnRunner.loadedJournal(): NoticeJournal? {
    journal?.let { return it }
    return try {
        NoticeJournal(journalStore.load(), clock = clock).also {
            journal = it
            // The unset buttons of App are deleted (read unread, deleted): now do it and then you have it cut off (see saveJournal)
            val pending = purges.journalPurges
            if (pending.isNotEmpty()) {
                it.removePackages { p -> MARK_ALL !in pending && p !in pending }
                // The status of memory (see dropLive): only those that were removed from the period -- normal notice after the same key was not moved
                for (w in pending) keyIn(w)?.let { (keyId, since) -> it.removeKey(keyId, since, since + LIVE_WINDOW_MS) }
                journalPurgesApplied = journalPurgesApplied + pending
            }
            // It's expired when read in: the memory has been removed, the file is in -- it's in there once
            if (it.expiredOnLoad || pending.isNotEmpty()) saveJournal() else publish(status)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** The deleted due date is either changed or left unsaved. The "summary of the day" is closed, or the log is not doing anything with its age. */
internal fun LearnRunner.tendJournal() {
    if (!on() || !digest()) return
    val j = loadedJournal() ?: return
    if (j.expire() || journalUnsaved > 0) saveJournal()
}

internal fun LearnRunner.saveJournal() {
    val j = journal ?: return
    j.expire()
    try {
        journalStore.save(j.data())
        journalUnsaved = 0
        // Press App to delete and save what you have done: don’t remember it anymore, so that when this app is allowed again in the future, you will also delete the new ones after that.
        if (journalPurgesApplied.isNotEmpty()) {
            purges.journalPurges = purges.journalPurges - journalPurgesApplied
            journalPurgesApplied = emptySet()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal save failed: ${e.javaClass.simpleName}")
        // Remember there's still something left: next time you sort it out, or you'll lose it
        if (journalUnsaved == 0) journalUnsaved = 1
    }
    publish(status)
}

/** Delete the entire file: the sum file in the memory (also delete if it cannot be read out). The batch being sent will be canceled in batches. */
internal fun LearnRunner.dropJournal() {
    if (notesApp != null) stopRequest()
    val had = journal?.size ?: 0
    journal = null
    journalUnsaved = 0
    // The whole piece was deleted, and there was nothing to do. It was not
    // Remember to be clear and clear when you read it
    journalPurgesApplied = emptySet()
    if (wipe("journal") { journalStore.wipe() }) {
        if (purges.journalPurges.isNotEmpty()) purges.journalPurges = emptySet()
    } else if (purges.journalPurges != setOf(MARK_ALL)) {
        purges.journalPurges = setOf(MARK_ALL)
    }
    if (had > 0) publish(status)
}

/**
 * Remove these apps from the original notification text. The same approach as [digestRemove]: if you delete it, write it into [purges] first and then save it, and then cross it out after saving it ([saveJournal]);
 * If you can't read it, then you can't. If you can't, it's not deleted, it's not written down
 * The files are still old - after the App is allowed again, the old original texts within two days can be read and summarized again.
 * Not because it can't be read: every change in the list brings a list that is not sufficiently qualified, the key library will be deleted from the original text.
 */
internal fun LearnRunner.journalRemove(packages: Set<String>) {
    if (packages.isEmpty()) return
    val j = loadedJournal()
    if (j == null) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        return
    }
    if (j.removePackages { it !in packages }) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        journalPurgesApplied = journalPurgesApplied + packages
        saveJournal()
    } else if (packages.any { it in purges.journalPurges }) {
        saveJournal()
    }
}

/**
 * For task reading notifications ([NoticeSource]): between [fromMs] and [toMs], the original notification text and segmented summary of the selected App. What the user wants in the task.
 * Summarizes or "Calls in the job" (the switch in the original text) and is null when the log cannot be read.
 */
internal fun LearnRunner.notices(fromMs: Long, toMs: Long): NoticeView? {
    if (!on() || !digest()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val j = loadedJournal() ?: return null
    // Delete before due: Readers should not have seen the reservation period passed
    if (j.expire()) saveJournal()
    // And you can't read it like "no sentence" when you can't read it: "I can't read it."
    val pool = freshDigest()
    val notes = pool?.all().orEmpty()
        .filter { ok(it.packageName) && it.toMs in fromMs until toMs }.sortedBy { it.fromMs }
    val (given, rest) = j.between(fromMs, toMs).partition { ok(it.packageName) }
    // There are a few (only one number) of Apps that were not given: the readers said, "There are still a few Apps that didn't look," not "there's nothing else today."
    val withheld = rest.filter { eligible(it.packageName) }.mapTo(HashSet()) { it.packageName }.size
    return NoticeView(j.completeSinceMs, given, notes, withheld, notesUnavailable = pool == null)
}

/**
 * The page uses: [note]. This sentence summarizes in sections which notices are written (see [NoticeJournal.around]; for users to see for themselves).
 *Expired items will be deleted first and then given. Upgraded in serial coroutines.
 */
internal fun LearnRunner.rawFor(note: DigestNote): RawNotices {
    if (!on() || !digest()) return RawNotices.Off
    val j = loadedJournal() ?: return RawNotices.Unavailable
    if (j.expire()) saveJournal()
    return RawNotices.Found(j.around(note.packageName, note.title, note.fromMs, note.toMs))
}
