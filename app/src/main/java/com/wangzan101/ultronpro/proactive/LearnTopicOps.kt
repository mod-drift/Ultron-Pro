package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.ContactPool
import com.wangzan101.ultronpro.core.proactive.ContactRelation
import com.wangzan101.ultronpro.core.proactive.DigestPool
import com.wangzan101.ultronpro.core.proactive.SpanKind
import com.wangzan101.ultronpro.core.proactive.TopicPool
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.PURGE_SENSITIVE
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_TOPIC
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_CONTACT
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_MERGE
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MERGE_INTO
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_NOTE
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_DAY
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_WEEK
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_MONTH

// Learning: Subject and contact delete, modify, merge, clear, and delete records
internal fun LearnRunner.deleteTopic(id: String) {
    val p = loadedPool() ?: return
    if (p.delete(id)) {
        // Write down first, then save: If the process is gone again and not saved, redo it the next time it is read (see [LearnPurges])
        val mark = MARK_TOPIC + id
        purges.topicPurges = purges.topicPurges - mark + mark
        topicPurgesApplied = topicPurgesApplied + mark
        topicsGone(setOf(id))
        save(p)
        dropBroken()
    }
}

/**
 * Incorporate the topic [fromId] into [intoId] (the user does on the topic page; Rules see [TopicPool.merge]): When pointing to [fromId] on events or contacts, it is changed to [intoId].
 * Don't go down the deletion route: the merged name doesn't go to 'No longer recorded', and the link isn't lost.
 *
 * Like deletion, first record it and then save it (see [LearnPurges]), then cross it out after it is saved; If it wasn't saved and the process is gone, next time it is read, redo it in the order recorded:
 * - The topic version: If you don't redo it, both topics in the document will still be there. After merging, the user deletes the merged one (deletion is remembered and will be redone),
 *   When re-editing, the file did not include this merge, and the one that was merged returned with its evidence, and its name was not listed in the "No longer recorded" section.
 * - The contact's copy: If you can't read it or have changed it but didn't save it, the file still links the merged ID; Once the topic is saved,
 *   Next time I organize them, I'll treat these connections as if they point to empty spaces.
 * This transaction is recorded twice at once ([LearnPurges.addToTopicsAndContacts]): If only half of the topic is recorded, the contact link will be lost when redone.
 *
 * There are only two IDs in the marker; when re-editing, both topics must be in the file. If one isn't in the file yet (just summarized and not saved), save it first; if not, don't merge—
 * Even after merging, I can't remember: the process is gone, the target is not in the file, this merge can't be restored, and the merged one has returned. When merging and separating are impossible and saving is limited, it's better not to do it.
 *
 * Save the contact first, then the topic: If the intermediate process disappears, the contact link is the current topic.
 */
internal fun LearnRunner.mergeTopic(fromId: String, intoId: String) {
    val p = loadedPool() ?: return
    if (p[fromId] == null || p[intoId] == null || fromId == intoId) return
    if ((fromId !in savedTopics || intoId !in savedTopics) && !save(p)) {
        log("learn merge not done: topic not saved")
        return
    }
    if (!p.merge(fromId, intoId)) return
    val mark = MARK_MERGE + fromId + MERGE_INTO + intoId
    purges.addToTopicsAndContacts(mark)
    topicPurgesApplied = topicPurgesApplied + mark
    buffer.remapTopic(fromId, intoId)
    val c = contactPool
    if (c == null) {
        // Contact not yet read: at the moment it is read, delete what you remember (including this item); If you can't read it, save it until you can
        loadedContacts()
    } else {
        c.remapTopic(fromId, intoId)
        contactPurgesApplied = contactPurgesApplied + mark
        saveContacts(c)
    }
    save(p)
}

/** Remembered merging: merged topic IDs, merged IDs; If the symbol is not merged or written incorrectly, it is null. */
internal fun LearnRunner.mergeIn(mark: String): Pair<String, String>? {
    if (!mark.startsWith(MARK_MERGE)) return null
    val ids = mark.removePrefix(MARK_MERGE).split(MERGE_INTO)
    return if (ids.size == 2 && ids[0].isNotEmpty() && ids[1].isNotEmpty()) ids[0] to ids[1] else null
}

/**
 * Clear all: Topics and contacts (contacts are not marked as "No longer recorded," so it is a restart). If any copy is unreadable, delete the entire file:
 * Clearing can't mean you can't do nothing just because you can't read it (when the contact person's list is deleted this way, the 'No Longer Recorded' list disappears: it can't be read or kept).
 * Clear and save the readable files as usual, and delete any old files saved separately.
 */
internal fun LearnRunner.clearAll() {
    // The batch currently being sent is canceled, and the unsent buffer is also cleared: otherwise, when you reply, the only cleared ones are added back, and the remaining notification text will be sent to the model after the update
    stopRequest()
    buffer.clear()
    val p = loadedPool()
    val topicsCleared: Boolean
    if (p != null) {
        topicsGone(p.all().map { it.id }.toSet())
        p.clear()
        // Cleared but not saved: The file is still old, but it was read back the next time it started. Then delete the file
        topicsCleared = save(p) || wipe("topics") { store.wipe() }
    } else {
        topicsCleared = wipe("topics") { store.wipe() }
        pool = TopicPool()
        topicsFlow.value = emptyList()
        topicsBlockedFlow.value = 0
    }
    val c = loadedContacts()
    val contactsCleared: Boolean
    if (c != null) {
        // If the memory is already empty, save it as usual: maybe it was deleted before but not saved, and the file is still old—in this case, skip and skip it.
        // Next, I crossed out the ones I remembered to be deleted; the old contacts will come back the next time I start them
        c.clear()
        contactsCleared = saveContacts(c) || wipe("contacts") { contactStore.wipe() }
    } else {
        contactsCleared = wipe("contacts") { contactStore.wipe() }
        contactPool = ContactPool()
        contactsFlow.value = ContactsView()
    }
    dropBroken()
    // Cleared or cleared, no more deleted items. If neither saved nor deleted (the file is still old): write it as "full clear",
    // The memory is already empty; cross it out the next time you save it; If the process is gone before then, clear it the next time it is read (see purgeTopics, purgeContacts)
    purges.topicPurges = if (topicsCleared) emptySet() else setOf(MARK_ALL)
    topicPurgesApplied = purges.topicPurges
    purges.contactPurges = if (contactsCleared) emptySet() else setOf(MARK_ALL)
    contactPurgesApplied = purges.contactPurges
    // Clear the original notification text and the day's news summary (if you can't delete it, remember them separately, see dropJournal and dropDigest).
    dropJournal()
    dropDigest()
    if (host != null) evaluate()
}

/** Turn off 'Sensitive Inference' and choose delete: delete topics marked as sensitive and remove the 'partner' vote from contacts. Write down the parts you can't read at the time, and make up when you can. */
internal fun LearnRunner.deleteSensitive() = purge(PURGE_SENSITIVE)

/** Clear the evidence of an app's topic and its contacts (also do not record it as "no longer recorded"). Write down the parts you can't read at the time, and make up when you can. */
internal fun LearnRunner.clearApp(packageName: String) = purge(packageName)

/** Delete a contact: the same session will no longer be remembered. */
internal fun LearnRunner.deleteContact(id: String) {
    loadedContacts()?.let {
        if (it.delete(id)) {
            val mark = MARK_CONTACT + id
            purges.contactPurges = purges.contactPurges + mark
            contactPurgesApplied = contactPurgesApplied + mark
            saveContacts(it)
            dropBroken()
        }
    }
}

/** User relationship setup; null means to pass the judgment back to ULTRON-PRO. */
internal fun LearnRunner.setContactRelation(id: String, relation: ContactRelation?) {
    loadedContacts()?.let { if (it.setRelation(id, relation)) saveContacts(it) }
}

/** Re-allow deleted topics (all at once). */
internal fun LearnRunner.allowDeletedTopics() {
    loadedPool()?.let { if (it.allowAgain()) save(it) }
}

/** Re-allow deleted contacts (all at once). */
internal fun LearnRunner.allowDeletedContacts() {
    loadedContacts()?.let { if (it.allowAgain()) saveContacts(it) }
}

/**
 * [what] is [PURGE_SENSITIVE] or a package name: delete one in each of the two parts. First, record [purges] before doing it, then cross out the deleted copy after it is saved:
 * So if the process can't be read at the time, or deleted but not saved, it will be redone the next time it is read ([[loadedPool]], [loadedContacts]].
 * Once saved, I don't remember it again, and I won't do it again later or delete any new ones I saved.
 */
internal fun LearnRunner.purge(what: String) {
    if (what != PURGE_SENSITIVE) {
        // The batch of apps currently being published (topics summarized or segmented) has been canceled, and the ones not yet posted in the buffer are also removed:
        // Otherwise, when you reply, you add the recently cleared topic and contacts back, and the remaining notification text will be sent to the model later
        if (notesApp == what || buffer.sending().firstOrNull()?.packageName == what) stopRequest()
        buffer.purge { it != what }
        // "Clear this app's sections" also clear those parts in the original notification text; If you can't read the log, delete the entire log (don't keep the original text and wait for future deletion).
        // When the switch was off, the log was already deleted
        if (on() && digest()) {
            if (loadedJournal() == null) {
                // Delete the entire copy; If you can't delete it, remember the dropJournal and rewrite it when you can read it
                dropJournal()
            } else {
                journalRemove(setOf(what))
            }
        }
        // Sentences and summaries at various levels: Even when the switch is closed, it remains clear. If you can't read it (the key base is temporarily unavailable), delete the entire copy—
        // It contains monthly summaries for two years; Write it down and rewrite it when you can read it (see loadedDigest)
        digestRemove(setOf(what), stopRequests = true)
    }
    purges.addToTopicsAndContacts(what)
    // This is what I just read out, and the moment I read it, I have already erased what I remembered (including this item).
    val hadTopics = pool != null
    val p = loadedPool()
    if (p != null && hadTopics) purgeTopics(p, setOf(what))
    val hadContacts = contactPool != null
    val c = loadedContacts()
    if (c != null && hadContacts) purgeContacts(c, setOf(what))
    dropBroken()
}

internal fun LearnRunner.purgeTopics(p: TopicPool, what: Set<String>) {
    if (what.isEmpty()) return
    val gone = HashSet<String>()
    // Follow the recorded order (see [LearnPurges]): Delete after merging, delete the merged one, and add its name to 'No longer recorded';
    // First, one name was deleted, then another with the same name was merged into another, and that name was merged. If you do it again after saving it, nothing changes:
    // The ID that was merged or deleted is no longer there, and the ID will no longer be shared with other topics
    for (w in what) when {
        w == MARK_ALL -> { gone += p.all().map { it.id }; p.clear() }
        w == PURGE_SENSITIVE -> gone += p.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> p.merge(from, into) }
        w.startsWith(MARK_TOPIC) -> w.removePrefix(MARK_TOPIC).let { if (p.delete(it)) gone += it }
        // Other markers aren't part of the topic pool (and can't be cleared as package names).
        w.startsWith(":") -> {}
        else -> gone += p.clearApp(w)
    }
    topicPurgesApplied = topicPurgesApplied + what
    topicsGone(gone)
    save(p)
}

internal fun LearnRunner.purgeContacts(c: ContactPool, what: Set<String>) {
    if (what.isEmpty()) return
    // Follow the order of writing. Merge the 'Remember': Connect the topic that was merged and merged, and change the one that was merged in
    for (w in what) when {
        w == MARK_ALL -> c.clear()
        w == PURGE_SENSITIVE -> c.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> c.remapTopic(from, into) }
        // Even when you're gone, you must record it as 'no longer recorded' (see [ContactPool.forget])
        w.startsWith(MARK_CONTACT) -> c.forget(w.removePrefix(MARK_CONTACT))
        w.startsWith(":") -> {}
        else -> c.clearApp(w)
    }
    contactPurgesApplied = contactPurgesApplied + what
    saveContacts(c)
}

/**
 * In the summary section, delete it again [marks] (package name: remove this app; Mark: the single deleted sentence, that day, that week, that month).
 * Return to the items that were actually deleted.
 */
internal fun LearnRunner.applyDigestPurges(d: DigestPool, marks: Set<String>): Set<String> = marks.filterTo(HashSet()) { w ->
    when {
        w == MARK_ALL -> d.clear()
        w.startsWith(MARK_NOTE) -> d.delete(w.removePrefix(MARK_NOTE))
        w.startsWith(MARK_DAY) -> w.removePrefix(MARK_DAY).toLongOrNull()?.let(d::deleteDay) ?: false
        w.startsWith(MARK_WEEK) -> w.removePrefix(MARK_WEEK).toLongOrNull()?.let { d.deleteSpan(SpanKind.Week, it) } ?: false
        w.startsWith(MARK_MONTH) -> w.removePrefix(MARK_MONTH).toLongOrNull()?.let { d.deleteSpan(SpanKind.Month, it) } ?: false
        w.startsWith(":") -> false
        else -> d.removePackages { it != w }
    }
}

/**
 * Removing things from the summary (see [[[1]) for the way [[marks]. If you delete something, first record it in [purges] and then save it; only cross it out once it's saved (see [saveDigest]):
 * If it wasn't saved and the process is gone again, it will be redone the next time it is read ([loadedDigest]). At this point, write down the entire section of what you can't read, and make up the work when you can.
 * Nothing was deleted, but some were not saved last time: Save again. [stopRequests]: If something is deleted, the summaries for the day (week, month) of the work are canceled.
 */
internal fun LearnRunner.digestRemove(marks: Set<String>, stopRequests: Boolean = false) {
    if (marks.isEmpty()) return
    val pending = purges.digestPurges
    val d = loadedDigest()
    if (d == null) {
        if (!pending.containsAll(marks)) purges.digestPurges = pending + marks
        return
    }
    val done = applyDigestPurges(d, marks)
    if (done.isNotEmpty()) {
        if (stopRequests && (dayInFlight != null || spanInFlight != null)) stopRequest()
        if (!purges.digestPurges.containsAll(done)) purges.digestPurges = purges.digestPurges + done
        digestPurgesApplied = digestPurgesApplied + done
        saveDigest(d)
    } else if (marks.any { it in purges.digestPurges }) {
        saveDigest(d)
    }
}

/** User deletes something: Both old files saved separately are deleted (the unreadable copy may still contain the recently deleted one). If you can't delete it, just make a note. */
internal fun LearnRunner.dropBroken() {
    wipe("topics copies") { store.dropBroken() }
    wipe("contacts copies") { contactStore.dropBroken() }
}

/** Delete returns true; If you can't delete it, just record it once, and return false. */
internal inline fun LearnRunner.wipe(what: String, block: () -> Unit): Boolean =
    try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn could not delete $what: ${e.javaClass.simpleName}")
        false
    }
