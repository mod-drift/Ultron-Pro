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

// Learn: Read, write, delete, and trigger daily/week/month summaries
/**
 * Task reading for inductive purposes ([NoticeSource.digests]): summaries for each day (week, month), with new ones first; Every app that only provides a basis still selects sentences,
 * The one that can't even be said is not listed. The condition is the same as [notices]; The saved copy is null when unreadable. Adjust the serial coroutine upward.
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
 * Before using the summary (assigning tasks or choosing which one to do): remove those past the retention period, and keep those that have been removed.
 * When the deadline expires, don't rely on the timer (watch off, no work); whoever reads it clears it first—otherwise, if you don't open the "What did ULTRON-PRO know" page, the expired summary will still be taken into the task.
 */
internal fun LearnRunner.freshDigest(): DigestPool? = loadedDigest()?.also { if (it.expire(dayOf(clock()))) saveDigest(it) }

/** Read it once if you haven't read it out; If it cannot be read (keystore temporarily unavailable, IO) is null, try again next time, never overwrite the file with an empty one. */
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
            // Delete those I remember but haven't been put in the market (those I couldn't read at the time or deleted but didn't save): I'm redoing it now. Only after saving it does it cross out from the memories (see saveDigest)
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

/** Saved and returned true. */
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
        // Deleted deleted items saved and not remembered, so you don't have to do it again later and delete any new ones saved afterward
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

/** The induction in memory reverts to the [data] state (the page changes accordingly). Deleted memories are unaffected: they have already been done in [data] and have been remembered until they were saved. */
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

/** The user deleted a sentence. */
internal fun LearnRunner.deleteNote(id: String) = digestRemove(setOf(MARK_NOTE + id))

/** Delete the entire file: files in memory (delete files if they cannot be read). */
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
    // Same as dropJournal: Once deleted, there is nothing left to rebuild; If you can't delete it, mark it as "clear it all," and when you can read it, clear it accordingly
    digestPurgesApplied = emptySet()
    purges.digestPurges = if (wipe("digest") { digestStore.wipe() }) emptySet() else setOf(MARK_ALL)
}

/** Topics are gone: no longer point to it in terms of events or contacts. */
internal fun LearnRunner.topicsGone(ids: Set<String>) {
    if (ids.isEmpty()) return
    buffer.forgetTopics(ids)
    val c = contactPool ?: loadedContacts() ?: return
    if (c.forgetTopics(ids)) saveContacts(c)
}

/**
 * Today's summary of which day to do (Level 2): The user just requested "from today to now" (only done if there is a sentence today); Otherwise, before today, there are sentences but not yet fully summarized,
 * That day's notice also included the earliest day, summarized in segments; None of them, so let's see if we should automatically make a copy of today's "up to now" ([DigestPool.todayAutoDue]).
 * If you tried [LearnTuning.DAY_TRIES_MAX] times in this process and still didn't work, don't try again. Not null.
 */
internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    if (!digest()) {
        // "Summary of Daily News" Closed: Items are still retained, and the deadline is calculated. The part that has already been read remains clear; It doesn't read documents specifically for clarity
        // (At this point, no one can get these summaries—no tasks given, and the page clears as soon as you open it.)
        digestPool?.let { if (it.expire(dayOf(now))) saveDigest(it) }
        return null
    }
    // Whenever I check if there's a summary to do, I first remove the expired ones: delete the saved summaries periodically, without relying on someone opening the page or tasks to read them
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
    // Today's one doesn't need to wait for users to click: when you've accumulated enough sentences or have been long enough from the previous one, it automatically creates a 'up to now' one
    if ((partialTries[today] ?: 0) < LearnTuning.DAY_TRIES_MAX && pool.todayAutoDue(today, now)) return today to true
    return null
}

internal fun LearnRunner.startOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

/** The user clicked "Summary of Today to Present": If there is a segment summary today, make one (marked as up to now), and after this day, will redo the full work. */
internal fun LearnRunner.digestToday() {
    if (!on() || !digest()) return
    todayWanted = true
    // Users are reading this page: what stops after failure doesn't stop either
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/** Users delete the daily summary of a given day. */
internal fun LearnRunner.deleteDay(day: Long) {
    loadedDigest() ?: return
    if (dayInFlight == day) stopRequest()
    if (day == dayOf(clock())) todayWanted = false
    digestRemove(setOf(MARK_DAY + day))
}

/**
 * Level 2 of daily message summary: Summarize the segments of each app for the day [day] into one account. Only the sentence at level 1 is included in the request, without informing the original text.
 * Agree, build the model, and pause after failure are all the same as other batches.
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
            // Sentences of apps that were cleared along the way: those sentences that were previously used are discarded entirely by setDay
            pool.setDay(day, input, it.lines, clock(), partial, it.brief)
            "${input.size} notes, ${pool.day(day)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.day(day)?.brief?.isNotEmpty() == true}"
        },
        tried = { (if (partial) partialTries else dayTries).let { it[day] = (it[day] ?: 0) + 1 } },
    )
}

/**
 * Summarizing which week or month to do now (levels 3 and 4): The user just requested "this week (month) to now" (only do it when there's something to summarize); Otherwise, it means it has already passed,
 * If you've finished the next level and haven't fully summarized the previous week, look at the month in the week when there's nothing to do. The next level doesn't say a word—no questions about the model, just record it as done.
 * If you tried [LearnTuning.SPAN_TRIES_MAX] times in this process and still didn't work, don't try again. Not null.
 */
internal fun LearnRunner.spanToDigest(now: Long): Triple<SpanKind, Long, Boolean>? {
    if (!digest()) return null
    val pool = loadedDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    fun given(kind: SpanKind, start: Long) = (spanTries[kind to start] ?: 0) >= LearnTuning.SPAN_TRIES_MAX
    // Automatic: only takes the complete next level as input; If you didn't have a single sentence during that period, just jot it down (no need to wait for the next level up).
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
            // Still waiting for the day to summarize (waiting for the number of times I tried but failed); There are also notifications that haven't been summarized in segments, etc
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
 * The user clicked "Summarize this week up to now": if there is a summary this week, make one copy (marked as up to now), and after the week ends, complete it again.
 * Today I have a new sentence. First, I will redo the summary of the day from today to now, then work on this week's work.
 */
internal fun LearnRunner.digestWeek() {
    if (!on() || !digest()) return
    if (loadedDigest()?.todayStale(dayOf(clock())) == true) todayWanted = true
    weekWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/**
 * The user clicked "Summarizing this month to now": first do today, this week (if counted as part of the month) up to now, then do this month's work.
 * If this week's summary is deleted by users, don't redo it (what you want is this month's, not this one); The same applies today (see [DigestPool.todayStale]).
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

/** Users delete summaries for a certain week (or month). */
internal fun LearnRunner.deleteSpan(kind: SpanKind, start: Long) {
    loadedDigest() ?: return
    if (spanInFlight == kind to start) stopRequest()
    // I just mentioned the "summary to now" and haven't done it yet: delete it and then stop doing it
    val today = dayOf(clock())
    if (kind == SpanKind.Week && start == DigestPool.weekOf(today)) weekWanted = false
    if (kind == SpanKind.Month && start == DigestPool.monthOf(today)) monthWanted = false
    digestRemove(setOf((if (kind == SpanKind.Week) MARK_WEEK else MARK_MONTH) + start))
}

/**
 * Levels 3 and 4 of daily news summary: Combine the daily summaries for each day of the week (weekly summaries for each week of the month) into one combination. Only the next level of sentence is put into the request.
 * [partial] is true for the user's request "up to now": the unfinished portion in the next level is also included.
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
            // Sentences deleted or cleared along the way: those sentences that were previously used are discarded entirely by setSpan
            pool.setSpan(kind, start, input, it.lines, clock(), partial, it.brief)
            "${input.size} lines in, ${pool.span(kind, start)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.span(kind, start)?.brief?.isNotEmpty() == true}"
        },
        tried = { spanTries[kind to start] = (spanTries[kind to start] ?: 0) + 1 },
    )
}
