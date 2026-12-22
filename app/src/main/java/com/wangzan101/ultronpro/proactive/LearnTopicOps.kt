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

// Learning: Themes and contacts are merged, cleared and deleted
internal fun LearnRunner.deleteTopic(id: String) {
    val p = loadedPool() ?: return
    if (p.delete(id)) {
        // Write it down first and then save it: If it is not saved and the process is gone, you will make it up next time you read it out (see [LearnPurges])
        val mark = MARK_TOPIC + id
        purges.topicPurges = purges.topicPurges - mark + mark
        topicPurgesApplied = topicPurgesApplied + mark
        topicsGone(setOf(id))
        save(p)
        dropBroken()
    }
}

/**
 * Merge topic [fromId] into [intoId] (done by the user on the topic page; see [TopicPool.merge] for rules): Change the pointer to [fromId] on the event or contact to [intoId].
 * The road is not deleted: the names that were dropped are not "not recorded" and the connections are not lost.
 *
 * Just like deletion, write it down first and then save it (see [LearnPurges]). Cross it out after it has been saved. If it is not saved or the process is gone, do it in the order you wrote down the next time you read it out:
 * - Topic part: If you don’t do it again, both topics will still be in the file. The user then deletes the merged one (the deletion is remembered and will be redone),
 *   The one that was not in the file at the time of the supplementing was returned with its evidence and the name was not in the "not recorded" book.
 * - The contact: it's not read or changed, it's still in the file or the id that dropped; the other one is on the subject
 * Next time I organize, I will treat these connections as pointing to empty spaces and remove them.
 * Record this in two copies at once ([LearnPurges.addToTopicsAndContacts]): If you only record the topic half, the connection on the contact will be lost when you make up the work.
 *
 * There are only two ids in the mark, and both topics must be in the file when making up. If there is a file that is not yet in the file (it has just been summarized and has not been saved), save it once. If it cannot be saved, it will not be merged——
 * I can’t remember the merge: once the process is gone, the target is not in the file, this merge cannot be restored, and the merged one is back. The merger cannot be separated and I would rather not do it when there is no way to save.
 *
 * Save the contact first and then the topic: the process is gone, and the contact is connected to the topic that is still there.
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
        // Contact hasn't read it yet: the moment it reads, the memory is taken away; if you can't read it, you can't read it until you can read it
        loadedContacts()
    } else {
        c.remapTopic(fromId, intoId)
        contactPurgesApplied = contactPurgesApplied + mark
        saveContacts(c)
    }
    save(p)
}

/** A memorized merge: the merged topic id, the merged id; the mark that is not a merge, or is written incorrectly is null. */
internal fun LearnRunner.mergeIn(mark: String): Pair<String, String>? {
    if (!mark.startsWith(MARK_MERGE)) return null
    val ids = mark.removePrefix(MARK_MERGE).split(MERGE_INTO)
    return if (ids.size == 2 && ids[0].isNotEmpty() && ids[1].isNotEmpty()) ids[0] to ids[1] else null
}

/**
 * Empty everything: topic and contact person (no more "record" is recorded, re-opening). Which one does not read, delete the entire file:
 * The emptied cannot be done because it cannot be read (the contact's name is not "not recorded" when it is deleted: it can't be read, it can't be kept).
 * Clear and save the readable files as usual, and delete the old files saved separately.
 */
internal fun LearnRunner.clearAll() {
    // The cancellations are being sent, the unsold ones are cleared: otherwise, the empty ones are added back and the rest of the notice text is sent to the model
    stopRequest()
    buffer.clear()
    val p = loadedPool()
    val topicsCleared: Boolean
    if (p != null) {
        topicsGone(p.all().map { it.id }.toSet())
        p.clear()
        // Emptyed but not stored: old files, read back next time. Then delete the files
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
        // It's empty, it's empty, it's empty, it's old, it's old, it's not old, it's not even there
        // Next, cross out the ones you remember to delete, and the old contacts will be back the next time you start them.
        c.clear()
        contactsCleared = saveContacts(c) || wipe("contacts") { contactStore.wipe() }
    } else {
        contactsCleared = wipe("contacts") { contactStore.wipe() }
        contactPool = ContactPool()
        contactsFlow.value = ContactsView()
    }
    dropBroken()
    // The last one was empty, left behind, and there was no deletion to be added. The last one was left undefended (in the old document or in the old one): remember a "clean" and write it down
    // The memory is empty, and next time it's saved, it's crossed off; before that, the process is gone, and next time it's emptied (see purgeTopics, purgeContacts)
    purges.topicPurges = if (topicsCleared) emptySet() else setOf(MARK_ALL)
    topicPurgesApplied = purges.topicPurges
    purges.contactPurges = if (contactsCleared) emptySet() else setOf(MARK_ALL)
    contactPurgesApplied = purges.contactPurges
    // The original notice and the summary of the information on the day are also cleared (unexpunged, each of them, see dropJournal, dropDigest)
    dropJournal()
    dropDigest()
    if (host != null) evaluate()
}

/** Turning down the "sensitive inference" and deleting it: delete sensitive topics, remove the contact's ticket for "partner." The one that you can't read at the time, and then add it to the text. */
internal fun LearnRunner.deleteSensitive() = purge(PURGE_SENSITIVE)

/** Clears a App: its evidence on the subject, and its contact (which is also not recorded in "no more records." The one that was not read at the time, can be read and added. */
internal fun LearnRunner.clearApp(packageName: String) = purge(packageName)

/** Delete a contact: the same conversation will not be remembered again. */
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

/** The user sets the relationship; null is returned to ULTRON-PRO for judgment. */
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
 * [what] is [PURGE_SENSITIVE] or a package name: delete both copies. Write down [purges] first and then cross it out after saving the deleted part:
 * Therefore, those that could not be read at the time, or those that were deleted but not saved and the process disappeared, will be made up the next time they are read out ([loadedPool], [loadedContacts]).
 * Once you save it, you won’t remember it anymore, you won’t do it again later, and you will delete the new ones you saved after that.
 */
internal fun LearnRunner.purge(what: String) {
    if (what != PURGE_SENSITIVE) {
        // The App is being cancelled, and the ones it hasn't sent out in the buffer are removed:
        // Otherwise, when you reply, you will add back the topics and contacts you just cleared, and the remaining notification text will be sent to the model later.
        if (notesApp == what || buffer.sending().firstOrNull()?.packageName == what) stopRequest()
        buffer.purge { it != what }
        // The "Cleaning this TK-KT" also clears the paragraphs in the original text; the log is then deleted as a whole (without waiting for the text to be deleted).
        // The time log was deleted when the switch was off
        if (on() && digest()) {
            if (loadedJournal() == null) {
                // The whole text; if it can't be deleted, dropJournal remember, read it and do it
                dropJournal()
            } else {
                journalRemove(setOf(what))
            }
        }
        // Words and levels: The switch is still on, so it's clear. It's not read, not deleted
        // It's got two years of monthly consolidation; write it down and do it when you can read it out (see loadedDigest)
        digestRemove(setOf(what), stopRequests = true)
    }
    purges.addToTopicsAndContacts(what)
    // It was read this time. It was written off the moment it was read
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
    // (a) Follow the sequence of the notes (see [LearnPurges]): and delete it only after the end, the one that is good and has entered it, and enters its name with the word "no more";
    // If one name is deleted first, and then another name with the same name is merged into another name, this name is considered merged. If you do it again if you have already saved it, nothing will change:
    // The one that was removed and deleted, the id, is gone, and the id will not be sent to any other subject
    for (w in what) when {
        w == MARK_ALL -> { gone += p.all().map { it.id }; p.clear() }
        w == PURGE_SENSITIVE -> gone += p.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> p.merge(from, into) }
        w.startsWith(MARK_TOPIC) -> w.removePrefix(MARK_TOPIC).let { if (p.delete(it)) gone += it }
        // Other marks are not about the theme pool
        w.startsWith(":") -> {}
        else -> gone += p.clearApp(w)
    }
    topicPurgesApplied = topicPurgesApplied + what
    topicsGone(gone)
    save(p)
}

internal fun LearnRunner.purgeContacts(c: ContactPool, what: Set<String>) {
    if (what.isEmpty()) return
    // Just keep it in the first place. Remember the merger: the one that goes in and goes in
    for (w in what) when {
        w == MARK_ALL -> c.clear()
        w == PURGE_SENSITIVE -> c.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> c.remapTopic(from, into) }
        // And if you're not there, you're gonna have to put "no more records."
        w.startsWith(MARK_CONTACT) -> c.forget(w.removePrefix(MARK_CONTACT))
        w.startsWith(":") -> {}
        else -> c.clearApp(w)
    }
    contactPurgesApplied = contactPurgesApplied + what
    saveContacts(c)
}

/**
 * Delete [marks] in the summary (package name: delete this App; mark: delete the sentence, day, week, month).
 * Return the number of items that have been deleted.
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
 * Delete things from the summary (see [applyDigestPurges] for [marks]). If you delete something, write it down in [purges] first and then save it, and then cross it out after you have saved it (see [saveDigest]):
 * If you have no record, you can't read it, and you can read it.
 * Nothing has been deleted, but there are some that were not saved last time: Save again. [stopRequests]: If you delete something, you can cancel the summary on the day (week, month).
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

/** Users delete: Both old files are deleted (and possibly only one in a copy that cannot be read). */
internal fun LearnRunner.dropBroken() {
    wipe("topics copies") { store.dropBroken() }
    wipe("contacts copies") { contactStore.dropBroken() }
}

/** If it is deleted, it returns true; if it cannot be deleted, only one entry is recorded, and it returns false. */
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
