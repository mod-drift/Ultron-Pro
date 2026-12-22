package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.DigestData
import com.wangzan101.ultronpro.core.proactive.DigestPool
import com.wangzan101.ultronpro.core.proactive.LearnTuning
import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.proactive.NoticeDay
import com.wangzan101.ultronpro.core.proactive.DigestLevel
import com.wangzan101.ultronpro.core.proactive.DigestLine
import com.wangzan101.ultronpro.core.proactive.DigestView
import com.wangzan101.ultronpro.core.proactive.DigestViewLine
import com.wangzan101.ultronpro.core.proactive.DigestsView
import com.wangzan101.ultronpro.core.proactive.NoticeSpan
import com.wangzan101.ultronpro.core.proactive.SpanKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_NOTE
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_DAY
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_WEEK
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.MARK_MONTH
import com.wangzan101.ultronpro.proactive.LearnRunner.Companion.AUTO_SPANS_MAX

// Learning: reading, writing, deleting and triggering / week / summary
/**
 * Summarize the saved tasks ([NoticeSource.digests]): summary for each day (week, month), the new one first; each app that only gives basis has selected sentences,
 * The one that you can't even read. The condition is the same as the [notices]; the one that you can't read is null. The line is up.
 */
internal fun LearnRunner.digests(which: DigestLevel): DigestsView? {
    if (!on() || !digest()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val pool = freshDigest() ?: return null
    var withheld = 0
    fun view(start: Long, end: Long, madeAtMs: Long, partial: Boolean, lines: List<DigestLine>, leftOut: Int): DigestView? {
        val (given, rest) = lines.filter { it.apps.isNotEmpty() }.partition { it.apps.all(ok) }
        withheld += rest.size
        return if (given.isEmpty()) null else DigestView(start, end, madeAtMs, partial, given.map { DigestViewLine(it.text, it.apps) }, leftOut)
    }
    val out = when (which) {
        DigestLevel.Day -> pool.days().mapNotNull { view(it.day, it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Week -> pool.spans(SpanKind.Week).mapNotNull { view(it.start, it.start + 6, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Month -> pool.spans(SpanKind.Month).mapNotNull {
            val cover = DigestPool.monthCover(it.start)
            view(cover.first, cover.last, it.madeAtMs, it.partial, it.lines, it.leftOut)
        }
    }
    return DigestsView(out, withheld)
}

/**
 * Before using the summary (assigning tasks and choosing which one to do): remove the ones that have passed the retention period first, and save the ones that have been removed.
 * The timer is not the timer, the person who reads it first -- or the page "ULTRON-PRO knows what" is not, the outdated summary is brought to the task.
 */
internal fun LearnRunner.freshDigest(): DigestPool? = loadedDigest()?.also { if (it.expire(dayOf(clock()))) saveDigest(it) }

/** Read once when it is not read; if it cannot be read (the keystore is temporarily unavailable, IO), it is null. Try again next time, and never cover the file with an empty one. */
internal fun LearnRunner.loadedDigest(): DigestPool? {
    digestPool?.let { return it }
    return try {
        DigestPool(digestStore.load()).also {
            digestPool = it
            notesFlow.value = it.all()
            daysFlow.value = it.days()
            weeksFlow.value = it.spans(SpanKind.Week)
            monthsFlow.value = it.spans(SpanKind.Month)
            removedFlow.value = removedOf(it)
            removedDaysFlow.value = it.removedDays()
            // The unset deletion (not read, deleted): now make it. Only then do it
            val pending = purges.digestPurges
            if (pending.isNotEmpty()) {
                applyDigestPurges(it, pending)
                digestPurgesApplied = digestPurgesApplied + pending
                saveDigest(it)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Returns true if saved. */
internal fun LearnRunner.saveDigest(pool: DigestPool): Boolean {
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
    return try {
        digestStore.save(pool.data())
        digestUnsaved = false
        // The deletions that have been done are saved: don’t remember them again, so as not to do it again in the future, and delete the new ones after this.
        if (digestPurgesApplied.isNotEmpty()) {
            purges.digestPurges = purges.digestPurges - digestPurgesApplied
            digestPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest save failed: ${e.javaClass.simpleName}")
        digestUnsaved = true
        false
    }
}

/** The summary in memory returns to what [data] looked like at that time (the page changes accordingly). Remembered deletions are not affected: they are already done in [data] and are remembered until saved. */
internal fun LearnRunner.restoreDigest(data: DigestData) {
    val pool = DigestPool(data)
    digestPool = pool
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
}

internal fun LearnRunner.removedOf(pool: DigestPool): Set<Pair<SpanKind, Long>> =
    SpanKind.entries.flatMapTo(HashSet()) { kind -> pool.removedSpans(kind).map { kind to it } }

/** The user deletes a sentence. */
internal fun LearnRunner.deleteNote(id: String) = digestRemove(setOf(MARK_NOTE + id))

/** Delete the entire file: the sum file in the memory (also delete if it cannot be read out). */
internal fun LearnRunner.dropDigest() {
    if (notesApp != null || dayInFlight != null || spanInFlight != null) stopRequest()
    digestPool = null
    digestUnsaved = false
    todayWanted = false
    weekWanted = false
    monthWanted = false
    dayTries.clear()
    partialTries.clear()
    spanTries.clear()
    if (notesFlow.value.isNotEmpty()) notesFlow.value = emptyList()
    if (daysFlow.value.isNotEmpty()) daysFlow.value = emptyList()
    if (weeksFlow.value.isNotEmpty()) weeksFlow.value = emptyList()
    if (monthsFlow.value.isNotEmpty()) monthsFlow.value = emptyList()
    if (removedFlow.value.isNotEmpty()) removedFlow.value = emptySet()
    if (removedDaysFlow.value.isNotEmpty()) removedDaysFlow.value = emptySet()
    // And there's nothing else to do with dropJournal:; the unexpunged is a "clean" and read it and empty it
    digestPurgesApplied = emptySet()
    purges.digestPurges = if (wipe("digest") { digestStore.wipe() }) emptySet() else setOf(MARK_ALL)
}

/** The topic is gone: it is no longer pointed to in events and contacts. */
internal fun LearnRunner.topicsGone(ids: Set<String>) {
    if (ids.isEmpty()) return
    buffer.forgetTopics(ids)
    val c = contactPool ?: loadedContacts() ?: return
    if (c.forgetTopics(ids)) saveContacts(c)
}

/**
 * Now, which day to take (2 level): the user just asked for "Today" (today there are sentences); otherwise, before today, there are sentences, not yet fully summarized,
 * The notifications for that day are also the earliest day that has been divided into sections; if there are none, let’s see if we should automatically make one for today’s “so far” ([DigestPool.todayAutoDue]).
 * If you have tried [LearnTuning.DAY_TRIES_MAX] times in this process and still failed, don’t try again. None is null.
 */
internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    if (!digest()) {
        // The "Consolidation of the day" is closed: the things are still in the books, the deadlines are set. The ones that have been read in are clear; they don't read the files for the sake of cleaning up
        // (No one can get these summaries at this time - no tasks are given, and the page will be cleared as soon as it is opened)
        digestPool?.let { if (it.expire(dayOf(now))) saveDigest(it) }
        return null
    }
    // Every time you see whether it's done, you remove the dues: the missing summaries are scheduled to be deleted, not read by the person who opened the page or the job
    val pool = freshDigest() ?: return null
    val today = dayOf(now)
    if (todayWanted) {
        if (pool.dayInput(today).isNotEmpty()) return today to true
        todayWanted = false
    }
    val j = journal
    pool.dueDay(today) { d ->
        (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX && (j == null || !j.hasPending(startOf(d), startOf(d + 1), eligible))
    }?.let { return it to false }
    // You don’t have to wait for the user to click today’s one: if you have saved enough sentences and it has been long enough since the last one, you will automatically make a “so far” one.
    if ((partialTries[today] ?: 0) < LearnTuning.DAY_TRIES_MAX && pool.todayAutoDue(today, now)) return today to true
    return null
}

internal fun LearnRunner.startOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

/** The user has asked for "summary of what has happened today": today, we have a subsumed version (marked to this day) and will be completed after this day. */
internal fun LearnRunner.digestToday() {
    if (!on() || !digest()) return
    todayWanted = true
    // Users are watching this page: Stopping after failure
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/** The user deletes the daily summary for a certain day. */
internal fun LearnRunner.deleteDay(day: Long) {
    loadedDigest() ?: return
    if (dayInFlight == day) stopRequest()
    if (day == dayOf(clock())) todayWanted = false
    digestRemove(setOf(MARK_DAY + day))
}

/**
 * 2 level summarized in the current day 's message: a single sub-section of [day] was consolidated for the day. Only sentence of 1 was requested, and no notification was given.
 * Agreeing, building a model, and pausing after failure are all the same as other batches.
 */
internal fun LearnRunner.sendDay(scope: CoroutineScope, day: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.dayInput(day)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    sendRollup(
        scope, "day digest", ProactiveCall.Day, pool,
        begin = {
            dayInFlight = day
            if (partial) todayWanted = false
        },
        request = { model, lang, z -> NoticeDay(model, lang).digest(input, z, appLabel) },
        apply = {
            // They were cleared on the way. App ..of the sentence.:And by the words of it, setDay Drop the whole sentence.
            pool.setDay(day, input, it.lines, clock(), partial, it.brief)
            "${input.size} notes, ${pool.day(day)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.day(day)?.brief?.isNotEmpty() == true}"
        },
        tried = { (if (partial) partialTries else dayTries).let { it[day] = (it[day] ?: 0) + 1 } },
    )
}

/**
 * Now what week and month to sum up (3, 4 level): The user just asked for "this week (this month) until now" (there's something to sum up); otherwise it's over, and it's over
 * The earliest week in which the next level has been completed and has not yet been fully summarized. If there is no week to do, look at the month again. If there is no sentence at the next level, it will be directly recorded as done without asking about the model.
 * If you have tried [LearnTuning.SPAN_TRIES_MAX] times in this process and failed, don’t try again. None is null.
 */
internal fun LearnRunner.spanToDigest(now: Long): Triple<SpanKind, Long, Boolean>? {
    if (!digest()) return null
    val pool = loadedDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    fun given(kind: SpanKind, start: Long) = (spanTries[kind to start] ?: 0) >= LearnTuning.SPAN_TRIES_MAX
    // Automatically: only complete lower level input; no direct entry at that time (the upper level does not have to wait for it)
    fun auto(kind: SpanKind, due: () -> Long?): Long? {
        repeat(AUTO_SPANS_MAX) {
            val start = due() ?: return null
            if (pool.spanInput(kind, start, withPartial = false).isNotEmpty()) return start
            pool.setSpan(kind, start, emptyList(), emptyList(), now, partial = false)
            saveDigest(pool)
            log("${kind.name.lowercase()} digest: nothing to merge, recorded empty")
        }
        return null
    }
    if (weekWanted) {
        val week = DigestPool.weekOf(today)
        if (pool.spanInput(SpanKind.Week, week, withPartial = true).isNotEmpty()) return Triple(SpanKind.Week, week, true)
        weekWanted = false
    }
    auto(SpanKind.Week) {
        pool.dueWeek(
            today,
            // It's still waiting for the day that's been summed up (and tried several times); and for those who have not been ordered to do so
            waitForDay = { d, owed ->
                (owed && (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX) || (j != null && j.hasPending(startOf(d), startOf(d + 1), eligible))
            },
            skip = { given(SpanKind.Week, it) },
        )
    }?.let { return Triple(SpanKind.Week, it, false) }
    if (monthWanted) {
        val month = DigestPool.monthOf(today)
        if (pool.spanInput(SpanKind.Month, month, withPartial = true).isNotEmpty()) return Triple(SpanKind.Month, month, true)
        monthWanted = false
    }
    auto(SpanKind.Month) {
        pool.dueMonth(today, waitForWeek = { w, owed -> owed && !given(SpanKind.Week, w) }, skip = { given(SpanKind.Month, it) })
    }?.let { return Triple(SpanKind.Month, it, false) }
    return null
}

/**
 * The user has asked for "summary of the week to the present": this week is a day of generalization (marked as so far as it is) and after this week it will be re-completed.
 * If there is a new sentence today, first summarize and redo the day from today to now, and then do this week.
 */
internal fun LearnRunner.digestWeek() {
    if (!on() || !digest()) return
    if (loadedDigest()?.todayStale(dayOf(clock())) == true) todayWanted = true
    weekWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/**
 * The user ordered "summary of this month to the present": this week, if it's in this month, is done until now, and this month.
 * This week's summary was deleted by the user and was not done in a manner that was not the same (this month's, not it); today's same thing (see [DigestPool.todayStale]).
 */
internal fun LearnRunner.digestMonth() {
    if (!on() || !digest()) return
    val today = dayOf(clock())
    val pool = loadedDigest()
    if (pool?.todayStale(today) == true) todayWanted = true
    val week = DigestPool.weekOf(today)
    if (DigestPool.monthOfWeek(week) == DigestPool.monthOf(today) && pool?.removedSpans(SpanKind.Week)?.contains(week) != true) weekWanted = true
    monthWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/** The user deletes the summary of a certain week (a certain month). */
internal fun LearnRunner.deleteSpan(kind: SpanKind, start: Long) {
    loadedDigest() ?: return
    if (spanInFlight == kind to start) stopRequest()
    // I just ordered "summarized" and didn't do it: I'm done
    val today = dayOf(clock())
    if (kind == SpanKind.Week && start == DigestPool.weekOf(today)) weekWanted = false
    if (kind == SpanKind.Month && start == DigestPool.monthOf(today)) monthWanted = false
    digestRemove(setOf((if (kind == SpanKind.Week) MARK_WEEK else MARK_MONTH) + start))
}

/**
 * The 3, 4 level, which is summarized in the current day of the week, is consolidated (the week of the month). Only the lower sentence is requested.
 * [partial] is for "To Now" for users: the one that hasn't finished in the next level is in it.
 */
internal fun LearnRunner.sendSpan(scope: CoroutineScope, kind: SpanKind, start: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.spanInput(kind, start, withPartial = partial)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    val name = "${kind.name.lowercase()} digest"
    sendRollup(
        scope, name, ProactiveCall.Span, pool,
        begin = {
            spanInFlight = kind to start
            if (partial) { if (kind == SpanKind.Week) weekWanted = false else monthWanted = false }
        },
        request = { model, lang, _ -> NoticeSpan(model, lang).digest(kind, start, input, appLabel) },
        apply = {
            // The sentence that was deleted and removed from the App: the whole sentence that was thrown out of setSpan by the setSpan according to the words that it used
            pool.setSpan(kind, start, input, it.lines, clock(), partial, it.brief)
            "${input.size} lines in, ${pool.span(kind, start)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.span(kind, start)?.brief?.isNotEmpty() == true}"
        },
        tried = { spanTries[kind to start] = (spanTries[kind to start] ?: 0) + 1 },
    )
}
