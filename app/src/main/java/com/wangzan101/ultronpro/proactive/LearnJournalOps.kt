package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.DigestNote
import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeView
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.LIVE_WINDOW_MS

// Learning: Reading and writing notification logs versus observed raw data
/** If you haven't read it yet, read it once (if there are no files, start remembering from now); If it can't be read (keybase temporarily unavailable, IO), it is null. Try again next time, and during this period, don't remember or save it. */
internal fun LearnRunner.loadedJournal(): NoticeJournal? {
    journal?.let { return it }
    return try {
        NoticeJournal(journalStore.load(), clock = clock).also {
            journal = it
            // Delete those you remember but haven't set them up yet, click the app to delete them (those that couldn't be read at the time or were deleted but didn't save): redo them now, and only cross them out after saving them (see saveJournal).
            val pending = purges.journalPurges
            if (pending.isNotEmpty()) {
                it.removePackages { p -> MARK_ALL !in pending && p !in pending }
                // Status display (see dropLive): Only remove the one period—normal notifications after the same key remain unchanged
                for (w in pending) keyIn(w)?.let { (keyId, since) -> it.removeKey(keyId, since, since + LIVE_WINDOW_MS) }
                journalPurgesApplied = journalPurgesApplied + pending
            }
            // When you load it, there are expired ones: they've already been removed from memory, but they're still in the file—save it again immediately (the saved version will refresh the number on the page).
            if (it.expiredOnLoad || pending.isNotEmpty()) saveJournal() else publish(status)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Delete expired ones; if there are changes or unsaved ones, save them back. "Daily Message Summary" is locked or the log is not yet in use, so do nothing. */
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
        // Deleted and saved by clicking 'Delete' in the app: 'No longer remembered' so that when the app is allowed again, you can delete all new notes after that
        if (journalPurgesApplied.isNotEmpty()) {
            purges.journalPurges = purges.journalPurges - journalPurgesApplied
            journalPurgesApplied = emptySet()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal save failed: ${e.javaClass.simpleName}")
        // Remember what you haven't saved: save it during the next reorganization (otherwise, those deleted at the end of the year won't be changed to take them to the market later)
        if (journalUnsaved == 0) journalUnsaved = 1
    }
    publish(status)
}

/** Delete the entire file: files in memory (delete files if they cannot be read). The batch currently being distributed has been dismissed from the segment summary. */
internal fun LearnRunner.dropJournal() {
    if (notesApp != null) stopRequest()
    val had = journal?.size ?: 0
    journal = null
    journalUnsaved = 0
    // The whole document was deleted, nothing else to rewrite. Files that can't be deleted (the file is still old, the one in memory has already been lost, but it comes back to the next read):
    // Record a 'complete clearance' and clear it as soon as you can read it
    journalPurgesApplied = emptySet()
    if (wipe("journal") { journalStore.wipe() }) {
        if (purges.journalPurges.isNotEmpty()) purges.journalPurges = emptySet()
    } else if (purges.journalPurges != setOf(MARK_ALL)) {
        purges.journalPurges = setOf(MARK_ALL)
    }
    if (had > 0) publish(status)
}

/**
 * Remove these apps from the original notification text. and [digestRemove] The same approach: after deletion, first record it in [purges] and then save it; only cross it out after saving ([saveJournal]);
 * At this point, note down what you can't read, and complete it when you can. ([loadedJournal]). If you don't remember it, if you can't read it, it means it wasn't deleted; if deleted, it wasn't saved, and the process disappears again
 * The files are still old—then the app is allowed again, and within two days, the old original text can be read and summarized again.
 * Don't delete the entire list just because you can't read it: [forgetApps] Every time the list changes, it brings the entire list that doesn't meet the requirements. If the keybase becomes unavailable for a while, all the original text will be deleted.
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
 * Tasks read notifications from ([[NoticeSource]): between [[fromMs] and [[toMs], summarizing the original notification text and segments of the selected app. Users request it in tasks.
 * Summary or "Ask for Notification in Tasks" (save the switch in the original text) is turned off and the log cannot be read, so it is null. Adjust the serial coroutine upward.
 */
internal fun LearnRunner.notices(fromMs: Long, toMs: Long): NoticeView? {
    if (!on() || !digest()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val j = loadedJournal() ?: return null
    // Delete expired items first: readers should not see those past the retention period
    if (j.expire()) saveJournal()
    // When summarizing that can't be read, don't treat it as 'no sentence' and give it out: give the original text as is, and also explain that the sentence can't be read at this time
    val pool = freshDigest()
    val notes = pool?.all().orEmpty()
        .filter { ok(it.packageName) && it.toMs in fromMs until toMs }.sortedBy { it.fromMs }
    val (given, rest) = j.between(fromMs, toMs).partition { ok(it.packageName) }
    // How many apps didn't give (just a number): The reader says "There are still a few apps I haven't watched," rather than "There are nothing else today."
    val withheld = rest.filter { eligible(it.packageName) }.mapTo(HashSet()) { it.packageName }.size
    return NoticeView(j.completeSinceMs, given, notes, withheld, notesUnavailable = pool == null)
}

/**
 * The page uses [note] to summarize which notices are written according to the paragraph (see [NoticeJournal.around]; For users to see for themselves).
 * Delete the expired ones first, then give them back. Adjust the serial coroutine upward.
 */
internal fun LearnRunner.rawFor(note: DigestNote): RawNotices {
    if (!on() || !digest()) return RawNotices.Off
    val j = loadedJournal() ?: return RawNotices.Unavailable
    if (j.expire()) saveJournal()
    return RawNotices.Found(j.around(note.packageName, note.title, note.fromMs, note.toMs))
}
