package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.ContactPool
import com.wangzan101.ultronpro.core.proactive.TopicPool
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job

// Learning: reading, writing, level and status of theme pools and contact pools
/** Read the topic pool once when it has not been read; if it cannot be read (the keystore is temporarily unavailable, IO), it is null. Try again next time, and never use the empty pool to cover the file. */
internal fun LearnRunner.loadedPool(): TopicPool? {
    pool?.let { return it }
    return try {
        TopicPool(store.load()).also {
            pool = it
            savedTopics = it.all().mapTo(HashSet()) { t -> t.id }
            topicsFlow.value = it.all()
            topicsBlockedFlow.value = it.blockedCount
            purgeTopics(it, purges.topicPurges)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn pool unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Read the contact once when it is not read out; if it is not read out, it will be null. Try again next time and never cover the file with an empty one. */
internal fun LearnRunner.loadedContacts(): ContactPool? {
    contactPool?.let { return it }
    return try {
        ContactPool(contactStore.load()).also {
            contactPool = it
            contactsFlow.value = ContactsView(it.all(), it.blockedCount)
            purgeContacts(it, purges.contactPurges)
            // Those saved by pressing the notification button in the past: those with the same name are merged into one (after completing the deletion of the notes above, the ones remembered are the previous IDs)
            if (it.adoptIdentities()) saveContacts(it)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn contacts unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Returns true if saved. */
internal fun LearnRunner.saveContacts(c: ContactPool): Boolean {
    contactsFlow.value = ContactsView(c.all(), c.blockedCount)
    return try {
        contactStore.save(c.data())
        // The corrections and deletions that have been made are now on the disk.
        if (contactPurgesApplied.isNotEmpty()) {
            purges.contactPurges = purges.contactPurges - contactPurgesApplied
            contactPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn contacts save failed: ${e.javaClass.simpleName}")
        false
    }
}

/** Returns true if saved. */
internal fun LearnRunner.save(p: TopicPool): Boolean {
    topicsFlow.value = p.all()
    topicsBlockedFlow.value = p.blockedCount
    return try {
        store.save(p.data())
        savedTopics = p.all().mapTo(HashSet()) { it.id }
        // The corrections and deletions that have been made are now on the disk.
        if (topicPurgesApplied.isNotEmpty()) {
            purges.topicPurges = purges.topicPurges - topicPurgesApplied
            topicPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // I can't save it, I can't leave it. I'll save it when I change it
        log("learn pool save failed: ${e.javaClass.simpleName}")
        false
    }
}

internal fun LearnRunner.budgetLeft(now: Long): Boolean = budgetOutDay != dayOf(now) &&
    // Summarizes by whole budget (deferred only for part of the budget; see [ProactiveBudget.triageExhausted])
    ProactiveBudget.exhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit()) == null

internal fun LearnRunner.dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()

internal fun LearnRunner.stopRequest() {
    val job = inFlight ?: return
    inFlight = null
    notesApp = null
    dayInFlight = null
    spanInFlight = null
    job.cancel()
    buffer.abort()
    log("learn request cancelled")
    slot.release(this)
    slot.wakeOthers(this)
}

internal fun LearnRunner.stopAndPublish(s: LearnStatus) {
    stopRequest()
    publish(s)
}

internal fun LearnRunner.bump(pkg: String, f: (LearnFeed) -> LearnFeed) {
    feed[pkg] = f(feed[pkg] ?: LearnFeed())
    publish(status)
}

internal fun LearnRunner.publish(s: LearnStatus) {
    status = s
    val summary = buffer.state.value
    mutable.value = LearnState(s, summary.total, summary.pending, lastDistilledAtMs, HashMap(feed), journal?.size ?: 0, journal?.packages().orEmpty())
}
