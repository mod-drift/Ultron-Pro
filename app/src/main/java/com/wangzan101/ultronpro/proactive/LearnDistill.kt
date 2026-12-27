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

// Learning: Refined, called, and implemented results of a batch of notifications
internal fun LearnRunner.evaluate() {
    try {
        evaluateOrThrow()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // External things (model configuration, usage ledger) must not cause the guards to fail (same as lock screen and judgment in the same operation).
        log("learn evaluate failed: ${e.javaClass.simpleName}")
        // A batch has been opened, but the request has not been sent: the problem is with something outside, not this batch. Keep it and wait a while before sending it
        if (inFlight == null && buffer.sending().isNotEmpty()) keepBatch(clock())
        // Requests already being sent are not active: reading the configuration error does not mean it should stop (if stopped, it has already calculated the money and will have to send again later). But this time, no new updates will be released.
        // But it only stays on when the screen is truly unlocked: if the lock screen status cannot be read or locked, it will stop as usual—locking the screen not sending messages is a hard rule
        if (inFlight != null && unlockedForSure()) publish(LearnStatus.Sending) else stopAndPublish(LearnStatus.Idle)
    }
}

/** The lock screen status can be read, and it's not locked. What you can't read doesn't count. */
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
    // Summarizing the missing last time: each time something happens, make up the deposit (before another summary is needed)
    if (digestUnsaved) digestPool?.let(::saveDigest)
    // When "Daily News Summary" is enabled, the days in the notification log that haven't been segmented or should be summarized are also pending
    val notesPending = digest() && (loadedJournal()?.pendingCount ?: 0) > 0
    val now = clock()
    val dayDue = dayToDigest(now)
    // Weekly and monthly summaries are placed after the day's summary: if there is a day you should do it, do it first
    val spanDue = if (dayDue == null) spanToDigest(now) else null
    if (buffer.pendingCount == 0 && !notesPending && dayDue == null && spanDue == null) return publish(LearnStatus.Idle)
    if (hooks.busy.value) return publish(LearnStatus.Busy)
    if (!budgetLeft(now)) return publish(LearnStatus.BudgetUsedUp)
    if (held(now)) return publish(LearnStatus.Waiting)
    // Determine that the other side is sending (wait until it finishes sending (it will ask you to review it again). Only one backend request for the active capability is sent at a time
    if (slot.heldByOther(this)) return publish(LearnStatus.Waiting)
    // The group that first summarized the topic; If there are no expirations, check the segment summaries to see if any are expiring. Send only one request at a time
    buffer.due(now, eligible)?.let { return send(scope, it) }
    // Summary still not saved (just added once above): No requests for sections, daily or weekly, or monthly (see digestUnsaved)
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
        // Model building (decrypting Key) error: not this batch, keep it; Pause for a while and try again, so you don't make another mistake with each one
        log("learn model unavailable: ${e.javaClass.simpleName}")
        keepBatch(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) {
        buffer.abort()
        return publish(LearnStatus.NoModel)
    }
    // After checking at the entrance, the configuration might have changed: if the model wasn't built using the agreed version, I wouldn't post it (event saved).
    if (!consented.covers(built.target)) {
        buffer.abort()
        log("learn not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val now = clock()
    // Topics for the model to see, and the t1 in its reply... Corresponding to each one; Items deleted during the request should be discarded when needed
    val allowSensitive = sensitive()
    // This app itself has proven it to be at the top: it's mostly still promoting those topics, and only when models see it can you cite it
    val shown = p.strongest(now, includeSensitive = allowSensitive, packageName = packageName).map { ExistingTopic(it.id, it.kind, it.label) }
    // If the contact cannot read it, don't ask the model to provide it (even if you do, it won't be saved).
    val contactsOn = loadedContacts() != null
    val lang = language()
    bump(packageName) { it.copy(batches = it.batches + 1) }
    publish(LearnStatus.Sending)
    // Note the assignment before starting: compare the request body with inFlight
    val job = scope.launch(start = CoroutineStart.LAZY) {
        // Throwing it here will bring down the entire guard (lock screen and hitbox are all inside): if something goes wrong while reading a reply, this batch only counts as failure
        val result = try {
            NoticeLearn(model, lang, allowSensitive, contactsOn).learn(packageName, events, shown)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("learn request failed: ${e.javaClass.simpleName}")
            LearnResult.Failed()
        }
        // It's no longer the one being posted (canceled, but the model has returned; A new batch may already be being issued): Nothing is being moved
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@send)
        // The same applies to results: if something goes wrong, just treat it as a failure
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
        // First, call the waiting judgment (judgment first), then see if you have anything else to post
        slot.wakeOthers(this@send)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}

/** Using the results of the previous batch: this batch looks as it is now (clicking or crossing it off may have arrived after being sent). There is no hanging point in the middle. */
internal fun LearnRunner.applyResult(p: TopicPool, packageName: String, result: LearnResult.Learned) {
    val events = buffer.sending()
    val now = clock()
    // Sensitive types are counted as switches at the moment of use: those turned off during the request, and those marked as sensitive are not accepted this time
    val applied = p.apply(packageName, events, result.signals, now, zone(), allowSensitive = sensitive())
    // Save the topic first, then the contact: When the topic connected to the contact is placed, the topic pool already exists (if the process disappears, the link pointing to the empty space will not be left behind).
    save(p)
    // Contact: Identity must be counted by the title before the finish title is cleared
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
        // Items that have been checked but the pool is confiscated (such as topics deleted during requests or sensitive categories closed midway) are also considered discarded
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

/** This batch was not summarized and discarded; Record one failure, pause for a while, then send the next batch. */
internal fun LearnRunner.dropBatch(now: Long) {
    val pkg = buffer.sending().firstOrNull()?.packageName
    // Pause before moving the buffer: When the buffer changes, it will rewatch the view, and by then it should be stopped
    failed(now)
    buffer.fail()
    if (pkg != null) bump(pkg) { it.copy(failed = it.failed + 1) }
}

/** This batch didn't get published, but it's not its fault (didn't connect the model, model creation error): left for summarization; Again, record one failure, pause for a while, and retweet. */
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

/** The previous batch hasn't been summarized and is still stalled. Clocks that have been dialed back (the remaining ones are longer than the longest level) do not count. */
internal fun LearnRunner.held(now: Long): Boolean =
    failures > 0 && now < holdUntilMs && holdUntilMs - now <= LearnTuning.FAILURE_HOLD_MS.last()
