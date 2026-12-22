package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.ContactDrop
import com.wangzan101.ultronpro.core.proactive.ExistingTopic
import com.wangzan101.ultronpro.core.proactive.LearnDrop
import com.wangzan101.ultronpro.core.proactive.LearnResult
import com.wangzan101.ultronpro.core.proactive.LearnTuning
import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.proactive.NoticeLearn
import com.wangzan101.ultronpro.core.proactive.TopicPool
import com.wangzan101.ultronpro.core.proactive.TriageGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// Learning: a set of notified extraction and adaptations and results landed
internal fun LearnRunner.evaluate() {
    try {
        evaluateOrThrow()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The outsider cannot be taken down by error (model configuration, volume books) (and lock screen, determination in the same job)
        log("learn evaluate failed: ${e.javaClass.simpleName}")
        // A batch has been opened and the request has not been sent: the wrong one is outside, not this one, keep it, stop and reissue
        if (inFlight == null && buffer.sending().isNotEmpty()) keepBatch(clock())
        // The request that has been made is still pending: reading the error in the configuration does not mean it should stop (it has already been calculated and has to be sent again). Only this time it is not new.
        // But only keep it when the screen is really not locked: the lock screen status cannot be read, or it is locked, or it is still stopped - it is a hard rule not to lock the screen
        if (inFlight != null && unlockedForSure()) publish(LearnStatus.Sending) else stopAndPublish(LearnStatus.Idle)
    }
}

/** The lock screen status can be read and is not locked. Those that cannot be read are not counted. */
internal fun LearnRunner.unlockedForSure(): Boolean =
    try { !readLocked() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }

internal fun LearnRunner.evaluateOrThrow() {
    val scope = host ?: return
    if (!on()) return stopAndPublish(LearnStatus.Off)
    if (readLocked()) return stopAndPublish(LearnStatus.Locked)
    when (TriageGate.of(true, consent(), hooks.target())) {
        TriageGate.NoModel -> return stopAndPublish(LearnStatus.NoModel)
        TriageGate.NeedsConsent -> return stopAndPublish(LearnStatus.NeedsConsent)
        else -> {}
    }
    if (inFlight != null) return publish(LearnStatus.Sending)
    // Summarize the last one that was not available: once in advance (not until recapitulation is done)
    if (digestUnsaved) digestPool?.let(::saveDigest)
    // When the "Consolidation of the day" is open, the day the notification log has not been numbered, and the day it is to be summarized is to be done
    val notesPending = digest() && (loadedJournal()?.pendingCount ?: 0) > 0
    val now = clock()
    val dayDue = dayToDigest(now)
    // Week and month summary is later: one day to do, one day to do
    val spanDue = if (dayDue == null) spanToDigest(now) else null
    if (buffer.pendingCount == 0 && !notesPending && dayDue == null && spanDue == null) return publish(LearnStatus.Idle)
    if (hooks.busy.value) return publish(LearnStatus.Busy)
    if (!budgetLeft(now)) return publish(LearnStatus.BudgetUsedUp)
    if (held(now)) return publish(LearnStatus.Waiting)
    // The decision is that it's going to be sent: when it's done, it'll call this side to read it again
    if (slot.heldByOther(this)) return publish(LearnStatus.Waiting)
    // The batch of summarized topics will be sent first; those that have not expired will be reviewed to see if any of them have expired in the segmented summary. Only send one request at a time
    buffer.due(now, eligible)?.let { return send(scope, it) }
    // The summary is still missing (a copy has just been added): no requests in the order, day, week, month (see digestUnsaved)
    if (digestUnsaved && (notesPending || dayDue != null || spanDue != null)) return publish(LearnStatus.StoreUnavailable)
    if (notesPending) {
        journal?.due(now, eligible, LearnTuning.NOTES_DUE_COUNT, LearnTuning.NOTES_DUE_AGE_MS)?.let { return sendNotes(scope, it) }
    }
    dayDue?.let { (day, partial) -> return sendDay(scope, day, partial) }
    spanDue?.let { (kind, start, partial) -> return sendSpan(scope, kind, start, partial) }
    publish(LearnStatus.Waiting)
}

internal fun LearnRunner.send(scope: CoroutineScope, packageName: String) {
    val p = loadedPool() ?: return publish(LearnStatus.StoreUnavailable)
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val events = buffer.begin(packageName)
    if (events.isEmpty()) return publish(LearnStatus.Idle)
    val built = try {
        hooks.model(ProactiveCall.Learn)
    } catch (e: Exception) {
        // Modeling error (to decrypt Key): Not this batch, keep it; stop trying again, before every one goes wrong again
        log("learn model unavailable: ${e.javaClass.simpleName}")
        keepBatch(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) {
        buffer.abort()
        return publish(LearnStatus.NoModel)
    }
    // The configuration may have changed after the door check: the model was not built with the agreed one, but not with the one
    if (!consented.covers(built.target)) {
        buffer.abort()
        log("learn not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val now = clock()
    // The subject of the model, the t1 that it answered, was deleted from the request and dropped it
    val allowSensitive = sensitive()
    // This App has itself been in the front line: it's probably still pushing the subject, and the model can see it and then it can be quoted
    val shown = p.strongest(now, includeSensitive = allowSensitive, packageName = packageName).map { ExistingTopic(it.id, it.kind, it.label) }
    // If you can't read it, you can't ask for a model
    val contactsOn = loadedContacts() != null
    val lang = language()
    bump(packageName) { it.copy(batches = it.batches + 1) }
    publish(LearnStatus.Sending)
    // Write down the job first and then start running: compare it with inFlight in the request body
    val job = scope.launch(start = CoroutineStart.LAZY) {
        // Throwing it here will bring down the guards: it's just a failure to read the responses
        val result = try {
            NoticeLearn(model, lang, allowSensitive, contactsOn).learn(packageName, events, shown)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("learn request failed: ${e.javaClass.simpleName}")
            LearnResult.Failed()
        }
        // It's not the one that's going to be working
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@send)
        // And it's the same when it comes to results: when an accident happens, it's when the batch fails
        try {
            val stillOk = runCatching { on() && eligible(packageName) && consent() == consented && consented.covers(hooks.target()) }
                .getOrDefault(false)
            if (!stillOk) {
                buffer.abort()
                log("learn result dropped: switch, app or consent changed")
            } else when (result) {
                is LearnResult.Learned -> {
                    applyResult(p, packageName, result)
                    failures = 0
                    holdUntilMs = 0L
                }
                is LearnResult.Failed -> if (result.unreachable) keepBatch(clock()) else dropBatch(clock())
                LearnResult.BudgetExhausted -> {
                    buffer.abort()
                    budgetOutDay = dayOf(clock())
                }
            }
            val drops = (result as? LearnResult.Learned)?.dropped.orEmpty().entries.joinToString(",") { "${it.key}=${it.value}" }
            val why = (result as? LearnResult.Failed)?.let { if (it.unreachable) " unreachable" else if (it.unreadable) " unreadable" else "" }.orEmpty()
            log("learn batch: ${result.javaClass.simpleName}$why, ${events.size} events" + if (drops.isEmpty()) "" else ", dropped $drops")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("learn apply failed: ${e.javaClass.simpleName}")
            if (buffer.sending().isNotEmpty()) dropBatch(clock())
        }
        // Call the waiting judgment first (judgment first), and then see if you have anything else to send.
        slot.wakeOthers(this@send)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}

/** Use the results of the previous batch: The current batch is used (clicking and crossing out may have arrived after it was sent). There is no hanging point in the middle. */
internal fun LearnRunner.applyResult(p: TopicPool, packageName: String, result: LearnResult.Learned) {
    val events = buffer.sending()
    val now = clock()
    // Sensitive class is calculated using this moment's switch: it was shut down on the way to request, and it was marked sensitive and not accepted this time
    val applied = p.apply(packageName, events, result.signals, now, zone(), allowSensitive = sensitive())
    //Save the topic first, then the contact: When the topic connected to the contact is placed, it must already be in the topic pool (if the process is gone in the middle, there will be no link pointing to the empty space)
    save(p)
    // Contact: The title to be used is counted before the title is removed from finish
    val contactDropped = HashMap(result.contactDropped)
    var contactsAccepted = 0
    val c = loadedContacts()
    if (c == null) {
        if (result.contacts.isNotEmpty()) contactDropped[ContactDrop.Off] = (contactDropped[ContactDrop.Off] ?: 0) + result.contacts.size
    } else {
        val r = c.apply(events, result.contacts, applied.byEvent, now, zone(), allowSensitive = sensitive())
        r.dropped.forEach { (k, v) -> contactDropped[k] = (contactDropped[k] ?: 0) + v }
        contactsAccepted = r.accepted
        if (c.maintain(now, p.all().map { it.id }.toSet()) || r.changed) saveContacts(c)
    }
    buffer.finish(applied.byEvent.mapKeys { (i, _) -> events[i].seq })
    lastDistilledAtMs = now
    bump(packageName) { f ->
        val dropped = HashMap(f.dropped)
        result.dropped.forEach { (k, v) -> dropped[k] = (dropped[k] ?: 0) + v }
        // I checked, I confiscated the pool
        if (applied.missing > 0) dropped[LearnDrop.NotApplied] = (dropped[LearnDrop.NotApplied] ?: 0) + applied.missing
        if (applied.blocked > 0) dropped[LearnDrop.Blocked] = (dropped[LearnDrop.Blocked] ?: 0) + applied.blocked
        val cd = HashMap(f.contactDropped)
        contactDropped.forEach { (k, v) -> cd[k] = (cd[k] ?: 0) + v }
        f.copy(
            distilled = f.distilled + events.size, accepted = f.accepted + applied.applied, dropped = dropped,
            contactsAccepted = f.contactsAccepted + contactsAccepted, contactDropped = cd,
        )
    }
}

/** This batch is not summarized, so throw it away; record a failure, stop for a while, and then send the next batch. */
internal fun LearnRunner.dropBatch(now: Long) {
    val pkg = buffer.sending().firstOrNull()?.packageName
    // Stop first and then move the buffer: once the buffer changes, it will be read again, and it must be stopped at that time.
    failed(now)
    buffer.fail()
    if (pkg != null) bump(pkg) { it.copy(failed = it.failed + 1) }
}

/** This batch was not shipped, but it was not a problem with it (the model was not connected, there was an error in building the model): it is reserved for summary; also record a failure, stop for a while and then send it again. */
internal fun LearnRunner.keepBatch(now: Long) {
    val pkg = buffer.sending().firstOrNull()?.packageName
    failed(now)
    buffer.abort()
    if (pkg != null) bump(pkg) { it.copy(failed = it.failed + 1) }
}

internal fun LearnRunner.failed(now: Long) {
    failures++
    holdUntilMs = now + LearnTuning.failureHoldMs(failures)
}

/** The previous batch has not been summarized and is still stopped. The clocks that have been set back (the remaining levels are longer than the longest level) do not count. */
internal fun LearnRunner.held(now: Long): Boolean =
    failures > 0 && now < holdUntilMs && holdUntilMs - now <= LearnTuning.FAILURE_HOLD_MS.last()
