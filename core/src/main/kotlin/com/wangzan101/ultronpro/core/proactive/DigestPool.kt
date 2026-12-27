package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * One-sentence paragraph summary (Level 1): Which app, which day (local calendar day, taking the latest date in the notification it references), the notification based on the date from time to time,
 * There are several sections; [title] is the common session name for these segments (only available when they are identical, taken from the notification itself, not provided by the model); [text] is the sentence written by the model (verified).
 * No original notice text is kept.
 */
@Serializable
data class DigestNote(
    val id: String,
    val packageName: String,
    val day: Long,
    val fromMs: Long,
    val toMs: Long,
    val count: Int,
    val title: String? = null,
    val text: String,
    /** When was this sentence written: The sentence written after completing the summary that day (the notification received last night after unlocking it), and the sentence must be redone that day. */
    val madeAtMs: Long = 0,
)

/**
 * A sentence in the day, week, and month summary, along with where it comes from (keep counting downward; if you delete any of the following items, remove this sentence as well):
 * [notes] is the ids of the piecewise inductions it relies on (only the ones that remain: after deleting the induction expires, it will be crossed out from here), [apps] which apps are the sentences from,
 * [days] refers to which day the induction is based on (only for sentences with weekly and monthly inductions), [[weeks] is which week the weekly induction is based on (only for sentences with monthly induction).
 */
@Serializable
data class DigestLine(
    val text: String,
    val notes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val days: List<Long> = emptyList(),
    val weeks: List<Long> = emptyList(),
)

/** Weekly induction (Level 3), monthly induction (Level 4). */
enum class SpanKind { Week, Month }

/**
 * Weekly or month-long summaries. [start] is the Monday of the week and the first day of the month (the epoch day of the local date).
 * [partial] is set to true when the user has not yet completed the "up to now" requirement; after the process is completed, a complete version will be redone; [inputCount] A few lines were inserted during the process.
 * [leftOut]: There are too many sentences in the next level, and you can't fit in a single request, so a few sentences aren't included—this one isn't written in full; you need to say it when giving tasks or showing users something.
 */
@Serializable
data class SpanDigest(
    val start: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val inputCount: Int = 0,
    val leftOut: Int = 0,
    /** A one-sentence overview of this set (model and sentence provided together, see [DayDigest.brief]); Nothing is empty. */
    val brief: String = "",
    /** The overview is written according to the sentences of which apps (see [DayDigest.briefApps]). */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the summary for this week (or this month): just a marker, with the reminder "Don't do it automatically." See [DigestPool.deleteSpan]. */
    val removed: Boolean = false,
)

/** A sentence included in weekly and monthly summary requests: [from] refers to which day's daily summary (for weekly induction) and which week's weekly (monthly) summary it comes from. */
class SpanInput(val from: Long, val line: DigestLine)

/**
 * Induction of a day (Level 2). [partial] is true when the day is not yet over and the user wants "up to now." After the day ends, a complete version will be redone;
 * [noteCount] is a paragraph summary of the request when doing it. [leftOut]: There were too many sentences that day, and I couldn't put them down in one request. A few sentences didn't go in—
 * This copy is not written exactly from the entire day ("complete" just means the day has passed); when giving tasks or showing to users, you should say so; Weekly and monthly summaries continue to use it, and this gap is still present.
 */
@Serializable
data class DayDigest(
    val day: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val noteCount: Int = 0,
    val leftOut: Int = 0,
    /**
     * This one-sentence summary: the model and sentence are given together, used for page indexing, not tasks. It refers to all the sentences in this section, not pointing to any particular sentence,
     * So if a sentence is removed from this section (deleting the content it relies on or clearing an app), the summary is also deleted—if it remains, the deleted items are still in the overview;
     * Delete a sentence of segmental summary, delete a day's (week) summary, or clear an app, and also clear all the summaries related to that day (see [DigestPool.clearBriefs]).
     * None is empty (model not given, unqualified, cleared).
     */
    val brief: String = "",
    /**
     * The overview is written according to the sentences of the apps: all sentences sent to the model are from the app, not just the few saved sentences. When clearing an app, press 'Recognize it'—
     * The saved sentences don't have enough apps to record: the model was written too much, but the few sentences that didn't save it might mention this app, and the overview was mentioned accordingly; Segment summarization leaves only a few days,
     * After that, you can't check which apps were on that day from them. Without an outline, it is empty.
     */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the day's summary: just a mark (no sentence), and the note "Don't do it automatically." See [DigestPool.deleteDay]. */
    val removed: Boolean = false,
)

/** The summary of the day's messages was saved. */
@Serializable
data class DigestData(
    val version: Int = 1,
    val notes: List<DigestNote> = emptyList(),
    val days: List<DayDigest> = emptyList(),
    val weeks: List<SpanDigest> = emptyList(),
    val months: List<SpanDigest> = emptyList(),
)

/**
 * Summary of the day's messages: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Sentences summarized by segments (Level 1) are only newly added, not rewritten, and are kept for [LearnTuning.NOTES_KEEP_DAYS] days;
 * Same-day summary (Level 2): one per day, reserved for [LearnTuning.DAYS_KEEP] days; Weekly summary (Level 3): one per week, reserved for [LearnTuning.WEEKS_KEEP_DAYS] days;
 * Monthly summary (Level 4) is set in January, with [LearnTuning.MONTHS_KEEP_DAYS] days. After the previous level finishes, the next level is not deleted: it can still be checked when verified.
 *
 * Each level only takes sentences from the next level as input (weekly daily induction, monthly weekly induction), only done after that period has passed; The next level was later redone, and the previous level was redone as well.
 * The week is Monday to Sunday; Count the week in the month it ends (Sunday).
 *
 * Delete and upload: Delete a sentence by segment, a daily summary, a weekly summary, or when clearing an app, remove all sentences that have been based on it at all levels
 * (The merged sentence still contains the events it mentioned.) Don't upload deleted items at the end of the day: the previous level is to keep it longer than the next one.
 *
 * Once deleted, it no longer does it automatically: after a user deletes a summary for a certain day, week, or month, a "deleted" mark (without a sentence) is left there. Afterwards, whether it still owes,
 * New sentences appear, or the next level is redone, no longer automatic; Only when the user requests "up to now" again will they redo it (the mark disappears).
 * The mark treats everyone as if it is absent: the reader ([days], [[[day], [spans], [[span]) cannot see it, and the previous level does not use it as input or redo it.
 * The marks are kept as long as the induction at that level; Clear all at once.
 */
class DigestPool(data: DigestData = DigestData(), private val newId: () -> String = { "d" + UUID.randomUUID().toString().replace("-", "").take(12) }) {
    private val notes = ArrayList<DigestNote>(data.notes)
    private val days = LinkedHashMap<Long, DayDigest>().apply { data.days.forEach { put(it.day, it) } }
    private val weeks = LinkedHashMap<Long, SpanDigest>().apply { data.weeks.forEach { put(it.start, it) } }
    private val months = LinkedHashMap<Long, SpanDigest>().apply { data.months.forEach { put(it.start, it) } }

    fun data(): DigestData = DigestData(
        notes = notes.toList(), days = days.values.sortedBy { it.day },
        weeks = weeks.values.sortedBy { it.start }, months = months.values.sortedBy { it.start },
    )

    /** Summary of the day for each day, with new ones listed first (excluding deleted by users). */
    fun days(): List<DayDigest> = days.values.filter { !it.removed }.sortedByDescending { it.day }

    fun day(day: Long): DayDigest? = days[day]?.takeIf { !it.removed }

    /** The days on which day the user deleted it were summarized (the page should clearly state "deleted and will not be done automatically"). */
    fun removedDays(): Set<Long> = days.values.filter { it.removed }.mapTo(HashSet()) { it.day }

    /** Was the day's summary deleted by the user (no longer automated)? */
    fun dayRemoved(day: Long): Boolean = days[day]?.removed == true

    /** Summarize which weeks (months) were deleted by the user (the page should clearly state "deleted and will not be done automatically"). */
    fun removedSpans(kind: SpanKind): Set<Long> = store(kind).values.filter { it.removed }.mapTo(HashSet()) { it.start }

    /**
     * Which day should be summarized for the day: Before [today], the earliest day among those days with segmented induction, [settled], as long as it has not yet been fully summarized for the day,
     * Or after completing the complete one, you write a new sentence for that day (when unlocking, you first summarize yesterday's summaries, and only after last night's notice are added in: you have to redo them, or those sentences won't be in any of them).
     * [settled] Asked if all the notifications for this day were summarized in segments (some haven't been done for now, otherwise the summary is half a day). Not null.
     */
    fun dueDay(today: Long, settled: (Long) -> Boolean): Long? = notes.asSequence().map { it.day }.distinct().sorted()
        .firstOrNull { it < today && needsDigest(it) && settled(it) }

    private fun needsDigest(day: Long): Boolean {
        val d = days[day] ?: return true
        // Deleted by the user: will no longer be done automatically
        if (d.removed) return false
        return d.partial || notes.any { it.day == day && it.madeAtMs > d.madeAtMs }
    }

    /**
     * Sentences sent to Level 2 on the day: from oldest to newest, up to [LearnTuning.DAY_NOTES_MAX] sentences. If there are more, each app takes turns getting it, and each app keeps the new one first:
     * Don't let a talkative app squeeze out the day's work from other apps (if you only have those last sentences, the morning's work is completely gone). Counts not placed are counted by [setDay].
     */
    fun dayInput(day: Long): List<DigestNote> {
        val all = notes(day)
        if (all.size <= LearnTuning.DAY_NOTES_MAX) return all
        val byApp = all.groupBy { it.packageName }.values.map { it.asReversed() }
        val picked = HashSet<String>()
        var round = 0
        while (picked.size < LearnTuning.DAY_NOTES_MAX && byApp.any { round < it.size }) {
            for (app in byApp) {
                if (picked.size >= LearnTuning.DAY_NOTES_MAX) break
                app.getOrNull(round)?.let { picked += it.id }
            }
            round++
        }
        return all.filter { it.id in picked }
    }

    /**
     * Record a summary of the day and replace the original one for that day. [input] refers to those sentences sent out (subscript corresponding to [NoteSignal.entries]).
     * Not a single word is remembered (this was done that day, nothing worth mentioning).
     */
    fun setDay(day: Long, input: List<DigestNote>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // If the sentence is no longer present (the app was deleted while requesting): the whole sentence is no. Simply crossing it out from the basis is not enough,
            // The sentence even mentions that app
            if (cited.isEmpty() || l.text.isBlank() || cited.any { it.id !in alive }) null
            else DigestLine(l.text, cited.map { it.id }, cited.map { it.packageName }.distinct())
        }
        // The time of completion is no earlier than the last sentence it is based on: otherwise, as soon as it is done, there will be a new sentence
        days[day] = DayDigest(
            day, maxOf(nowMs, input.maxOfOrNull { it.madeAtMs } ?: 0), out, partial, input.size,
            leftOut = (notes.count { it.day == day } - input.size).coerceAtLeast(0),
            // Some of the sentences sent out were deleted during the request: the summary was written in full, possibly referring to the deleted sentence—even if not a single sentence was missing
            // (I quoted it in the lines I wrote too much about the model and didn't save it, and I also mentioned the overview), but I didn't want it either
            brief = if (input.all { it.id in alive }) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.map { it.packageName }.distinct()) }
    }

    // ---- Weekly Induction (Level 3), Monthly Induction (Level 4) ----

    private fun store(kind: SpanKind) = if (kind == SpanKind.Week) weeks else months

    /** Summary of each week (month), with new ones first (excluding deleted by users). */
    fun spans(kind: SpanKind): List<SpanDigest> = store(kind).values.filter { !it.removed }.sortedByDescending { it.start }

    fun span(kind: SpanKind, start: Long): SpanDigest? = store(kind)[start]?.takeIf { !it.removed }

    /** The next level is a set: which day (or week), when it was made, whether it was "up to now," the sentences inside, and the lines it missed when it did it itself. */
    private class Lower(val key: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestLine>, val leftOut: Int)

    /**
     * The next few items for this week (or month): daily summaries for each day of the week, weekly summaries for each week (ending the month); From old to new.
     * The few deleted by the user do not count: improper input does not count as "completed next level," and their time does not count as "redone for the next level."
     */
    private fun lower(kind: SpanKind, start: Long): List<Lower> = when (kind) {
        SpanKind.Week -> days.values.filter { !it.removed && weekOf(it.day) == start }.sortedBy { it.day }.map { Lower(it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        SpanKind.Month -> weeks.values.filter { !it.removed && monthOfWeek(it.start) == start }.sortedBy { it.start }.map { Lower(it.start, it.madeAtMs, it.partial, it.lines, it.leftOut) }
    }

    /** Time to complete the next level (not a single copy is empty): Whether the previous level has it and whether to redo it depends on the completeness. */
    private fun settledLower(kind: SpanKind, start: Long): List<Long> = lower(kind, start).filter { !it.partial }.map { it.madeAtMs }

    /** Whether to redo this week (or month): The next level is complete, but this level does not, only "up to now," or after finishing, the next level has been redone. */
    private fun needsSpan(kind: SpanKind, start: Long): Boolean {
        val made = settledLower(kind, start)
        if (made.isEmpty()) return false
        val d = store(kind)[start] ?: return true
        // Deleted by the user: will no longer be done automatically
        if (d.removed) return false
        return d.partial || made.any { it > d.madeAtMs }
    }

    /** This day still owes you a summary of the day (there are sentences but not complete, or new sentences come after finishing). */
    private fun dayOwed(day: Long): Boolean = notes.any { it.day == day } && needsDigest(day)

    /** This week still owes weekly summaries: to (re)do it, or there are days owed to the day's summary (after finishing, the week will be done). */
    private fun weekOwed(week: Long): Boolean = needsSpan(SpanKind.Week, week) || (week..week + 6).any(::dayOwed)

    /**
     * Weekly summary for which week: [today] The earliest week before the current week, or the week to be redone. Every day of this week starts with [[waitForDay]
     * (That day, does it still owe a summary of the day): If you say you want to wait, don't do it this week—wait for what you owe to finish; if you try several times and it doesn't work, then stop waiting,
     * There are also notifications that haven't been summarized in segments, etc. [skip] She said she tried several times this week but failed, and decided not to do it this time. Not null.
     */
    fun dueWeek(today: Long, waitForDay: (day: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisWeek = weekOf(today)
        return days.keys.asSequence().map(::weekOf).distinct().sorted().firstOrNull { w ->
            w < thisWeek && needsSpan(SpanKind.Week, w) && !skip(w) && (w..w + 6).none { waitForDay(it, dayOwed(it)) }
        }
    }

    /**
     * Which month should be summarized: [today] The earliest month before the month in which it is (redone). Every week of this month (ending this month) first asks [[waitForWeek]
     * (That week, does it still owe a weekly summary): If you say you have to wait, don't do it this month. [skip] Said not to do this month this time. Not null.
     */
    fun dueMonth(today: Long, waitForWeek: (week: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisMonth = monthOf(today)
        // Weeks with things in this month: some summarize the day, some have sentences
        val known = (days.keys.asSequence() + notes.asSequence().map { it.day }).map(::weekOf).distinct().toList()
        return weeks.keys.asSequence().map(::monthOfWeek).distinct().sorted().firstOrNull { m ->
            m < thisMonth && needsSpan(SpanKind.Month, m) && !skip(m) &&
                known.none { w -> monthOfWeek(w) == m && waitForWeek(w, weekOwed(w)) }
        }
    }

    /** Should we redo today's summary and then summarize upward: there are sentences today, but no summary of the day, or a new sentence appears after finishing. */
    /**
     * For today's "up to now" daily summary, should it be done automatically (see the threshold in [LearnTuning.TODAY_AUTO_MIN_NOTES]).
     * Today's deleted content by users is not automatically restored.
     */
    fun todayAutoDue(today: Long, nowMs: Long): Boolean {
        val d = days[today]
        if (d?.removed == true) return false
        if (d != null && nowMs - d.madeAtMs < LearnTuning.TODAY_AUTO_INTERVAL_MS) return false
        val fresh = notes.filter { it.day == today && (d == null || it.madeAtMs > d.madeAtMs) }
        if (fresh.size < LearnTuning.TODAY_AUTO_MIN_NOTES) return false
        return fresh.size >= LearnTuning.TODAY_AUTO_READY_NOTES || nowMs - fresh.minOf { it.madeAtMs } >= LearnTuning.TODAY_AUTO_WAIT_MS
    }

    fun todayStale(today: Long): Boolean {
        val d = days[today]
        // Today's one was deleted by a user: I took this week's and this month's posts, and didn't just revert it while I was at it
        if (d?.removed == true) return false
        return notes.any { it.day == today && (d == null || it.madeAtMs > d.madeAtMs) }
    }

    /**
     * Input for weekly (monthly) summaries: sentences for each section at the next level, arranged in order of old to newest. [withPartial] is false, only the complete copies are used (automated, not half as input).
     * The total word count must not exceed [LearnTuning.SPAN_INPUT_CHARS]: if exceeded, each copy takes turns, keeping the sentence at the front (the next level is arranged by importance).
     */
    fun spanInput(kind: SpanKind, start: Long, withPartial: Boolean): List<SpanInput> {
        val groups = lower(kind, start).filter { withPartial || !it.partial }.map { it.key to it.lines.filter { l -> l.text.isNotBlank() } }
        val taken = IntArray(groups.size)
        var chars = 0
        var round = 0
        var full = false
        while (!full && groups.indices.any { round < groups[it].second.size }) {
            for (i in groups.indices) {
                val line = groups[i].second.getOrNull(round) ?: continue
                if (chars > 0 && chars + line.text.length > LearnTuning.SPAN_INPUT_CHARS) { full = true; break }
                taken[i] = round + 1
                chars += line.text.length
            }
            round++
        }
        return groups.flatMapIndexed { i, (from, lines) -> lines.take(taken[i]).map { SpanInput(from, it) } }
    }

    /**
     * Record a weekly (or month) summary and replace the original one. [input] refers to those sentences sent out (subscript corresponding to [NoteSignal.entries]).
     * Not a single word was remembered (I did it, but nothing worth mentioning). Record each sentence to the end: based on which days (weeks), which segments and summaries, and which apps.
     */
    fun setSpan(kind: SpanKind, start: Long, input: List<SpanInput>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        // Is the sent sentence still there? Recognize it by text and app, not by the entire record—when the request is in progress, it is summarized in segments and expired, and a few IDs on the sentence will be crossed out, but the sentence itself remains unchanged
        fun there(i: SpanInput): Boolean = when (kind) {
            SpanKind.Week -> days[i.from]?.lines
            SpanKind.Month -> weeks[i.from]?.lines
        }?.any { it.text == i.line.text && it.apps == i.line.apps } == true
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // If the sentence is no longer present (deleted while requesting, or its app was deleted): the whole sentence is 'no'
            if (cited.isEmpty() || l.text.isBlank() || cited.any { !there(it) }) null
            else DigestLine(
                l.text,
                notes = cited.flatMap { it.line.notes }.distinct().filter { it in alive },
                apps = cited.flatMap { it.line.apps }.distinct(),
                days = if (kind == SpanKind.Week) cited.map { it.from }.distinct() else cited.flatMap { it.line.days }.distinct(),
                weeks = if (kind == SpanKind.Month) cited.map { it.from }.distinct() else emptyList(),
            )
        }
        // The completion time is no earlier than the time of any next level; otherwise, the next level will be redone right after the finish.
        val made = maxOf(nowMs, lower(kind, start).maxOfOrNull { it.madeAtMs } ?: 0)
        // How many lines are there in the next level, and a few lines are included: the missing ones are those that can't be put down. Anything you missed during the next level counts—
        // I wrote a weekly summary based on an incomplete summary of the day, but I also didn't see the whole of that week
        val used = lower(kind, start).filter { partial || !it.partial }
        val available = used.sumOf { l -> l.lines.count { it.text.isNotBlank() } }
        store(kind)[start] = SpanDigest(
            start, made, out, partial, input.size,
            leftOut = (available - input.size).coerceAtLeast(0) + used.sumOf { it.leftOut },
            // Same as [setDay]: The sentence sent contains requests that disappeared while in transit (summaries for that day or week were deleted, their apps were cleared), and the summary is not good
            brief = if (input.all(::there)) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.flatMap { it.line.apps }.distinct()) }
    }

    /**
     * Summary of user deletion for a certain week (or month): leave a "deleted" mark in place, no longer doing it automatically; What was deleted was the weekly summary; in the monthly summary, sentences that were based on it were also removed.
     * If this copy does not exist or has already been deleted, returns false.
     */
    fun deleteSpan(kind: SpanKind, start: Long): Boolean {
        val d = store(kind)[start]?.takeIf { !it.removed } ?: return false
        store(kind)[start] = SpanDigest(start, d.madeAtMs, emptyList(), removed = true)
        if (kind == SpanKind.Week) {
            dropLines(fromDays = false) { start in it.weeks }
            // Monthly summary and clearing (Monday falls within the week or month)
            clearBriefs(start, fromDay = false)
        }
        return true
    }

    /**
     * [day] The events of this day were deleted: the summaries of this day, its week, and the month were all erased, regardless of whether sentences were removed as a result.
     * The overview may mention the few sentences the model wrote too much and didn't save ([NoteDrop.OverLimit]); Such sentences have no records to check, so when deleting, you can only clear the summary along with it.
     * [fromDay] is false, only the week and month are cleared. Returns true for cleared items.
     */
    private fun clearBriefs(day: Long, fromDay: Boolean = true): Boolean {
        var changed = false
        if (fromDay) days[day]?.takeIf { it.brief.isNotEmpty() }?.let { days[day] = it.copy(brief = ""); changed = true }
        val week = weekOf(day)
        weeks[week]?.takeIf { it.brief.isNotEmpty() }?.let { weeks[week] = it.copy(brief = ""); changed = true }
        val month = monthOfWeek(week)
        months[month]?.takeIf { it.brief.isNotEmpty() }?.let { months[month] = it.copy(brief = ""); changed = true }
        return changed
    }

    /** The summary is only kept when the accepted sentences are not missing or missing (when requesting in transit, the missing sentences will be discarded as a whole, see [setDay]). */
    private fun kept(brief: String?, stored: Int, given: Int): String = if (stored > 0 && stored == given) brief.orEmpty() else ""

    /**
     * For sentences matching [gone] at the above levels, remove [fromDays] as true. Starting from the current day, otherwise only the week and month are changed. Returns true for those removed.
     * Remove the part of the sentence and clear the summary as well (see [DayDigest.brief]).
     */
    private fun dropLines(fromDays: Boolean, gone: (DigestLine) -> Boolean): Boolean {
        var changed = false
        if (fromDays) for ((k, d) in days.entries.toList()) {
            val left = d.lines.filterNot(gone)
            if (left.size != d.lines.size) { days[k] = d.copy(lines = left, brief = ""); changed = true }
        }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) {
            val left = d.lines.filterNot(gone)
            if (left.size != d.lines.size) { m[k] = d.copy(lines = left, brief = ""); changed = true }
        }
        return changed
    }

    fun all(): List<DigestNote> = notes.toList()

    /** A sentence for a certain day, based on the notification time, from old to new. */
    fun notes(day: Long): List<DigestNote> = notes.filter { it.day == day }.sortedBy { it.fromMs }

    /**
     * Summarize and summarize a batch of sections. [entries] is the batch that was sent out (subscript corresponding to [NoteSignal.entries]); The app is a batch we divide and not come from the model.
     * Returned and wrote a few new lines.
     */
    fun add(packageName: String, entries: List<NoticeEntry>, signals: List<NoteSignal>, zone: ZoneId, nowMs: Long = 0): Int {
        var added = 0
        for (s in signals) {
            val cited = s.entries.distinct().filter { it in entries.indices }.map { entries[it] }
            if (cited.isEmpty() || s.text.isBlank()) continue
            val from = cited.minOf { it.atMs }
            val to = cited.maxOf { it.atMs }
            val title = cited.map { it.title }.distinct().singleOrNull()?.takeIf(String::isNotBlank)
                ?.let { ContactIdentity.displayName(it) }
            var id = newId()
            while (notes.any { it.id == id }) id = newId()
            notes += DigestNote(id, packageName, TopicPool.dayOf(to, zone), from, to, cited.size, title, s.text, nowMs)
            added++
        }
        return added
    }

    /**
     * Items outside the retention period are removed ([today] is today's epoch day). Returns true for those removed. Do not upload by expiration: keep the sentences from all levels above.
     *
     * Level 4 is the same algorithm: counting from the last day it managed, if you keep N days, remove the N+1 day—the last day of the sentence and the day's induction is that day,
     * Weekly summary is Sunday, and monthly summary is the last day of the month. (If you count from the beginning of the month, it will be deleted nearly a month earlier than other level 3 systems.) )
     */
    fun expire(today: Long): Boolean {
        val a = notes.removeAll { it.day < today - LearnTuning.NOTES_KEEP_DAYS }
        val b = days.keys.removeAll { it < today - LearnTuning.DAYS_KEEP }
        val c = weeks.keys.removeAll { it + 6 < today - LearnTuning.WEEKS_KEEP_DAYS }
        val d = months.keys.removeAll { lastDayOfMonth(it) < today - LearnTuning.MONTHS_KEEP_DAYS }
        // Summary of paragraphs deleted at the end of the sentence should be crossed out from the basis of sentences at each level: they can no longer be deleted individually, leaving the ID just takes up space for nothing
        if (a) forgetDeadNotes()
        return a || b || c || d
    }

    /** [monthStart] The last day of that month (Epoch Day). */
    private fun lastDayOfMonth(monthStart: Long): Long = java.time.LocalDate.ofEpochDay(monthStart).plusMonths(1).toEpochDay() - 1

    private fun forgetDeadNotes() {
        val alive = notes.mapTo(HashSet()) { it.id }
        fun trim(lines: List<DigestLine>): List<DigestLine>? =
            if (lines.none { l -> l.notes.any { it !in alive } }) null else lines.map { l -> l.copy(notes = l.notes.filter { it in alive }) }
        for ((k, d) in days.entries.toList()) trim(d.lines)?.let { days[k] = d.copy(lines = it) }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) trim(d.lines)?.let { m[k] = d.copy(lines = it) }
    }

    /** Apps that no longer summarize: remove segmental inductions; Remove the sentences that were based on it in the day, week, and month summaries (even if they also reference other apps). Returns true with changes. */
    fun removePackages(keep: (String) -> Boolean): Boolean {
        // The days when it had sentences: even if no preserved sentences were based on it, the summary was cleared (see [clearBriefs])
        val touched = notes.filter { !keep(it.packageName) }.mapTo(HashSet()) { it.day }
        val a = notes.removeAll { !keep(it.packageName) }
        val b = dropLines(fromDays = true) { line -> !line.apps.all(keep) }
        var c = false
        for (day in touched) if (clearBriefs(day)) c = true
        // Summarize the days deleted by the deadline and can't be found: based on the source I recorded in the summary. Overview of uncited sources (saved before adding this item)
        // It's hard to say who wrote it, but when cleaning the app, it was all cleared together
        fun stale(brief: String, apps: List<String>) = brief.isNotEmpty() && (apps.isEmpty() || !apps.all(keep))
        for ((k, d) in days.entries.toList()) if (stale(d.brief, d.briefApps)) { days[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) {
            if (stale(d.brief, d.briefApps)) { m[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        }
        return a || b || c
    }

    /**
     * Users delete a day's summary: leave a "deleted" mark on the spot and no longer do it automatically (even if they receive a notification for that day later);
     * In the weekly and monthly summaries, sentences based on the day were omitted. If this copy does not exist or has already been deleted, returns false.
     */
    fun deleteDay(day: Long): Boolean {
        val d = days[day]?.takeIf { !it.removed } ?: return false
        days[day] = DayDigest(day, d.madeAtMs, emptyList(), removed = true)
        dropLines(fromDays = false) { day in it.days }
        clearBriefs(day, fromDay = false)
        return true
    }

    /**
     * The user deleted a sentence to summarize by paragraph. The sentences that were based on it in the day, week, and month summaries are also omitted: the merged sentences still contain the things it mentioned, so deleting only this sentence is equivalent to not deleting at all.
     * Returns true with changes.
     */
    fun delete(id: String): Boolean {
        val day = notes.firstOrNull { it.id == id }?.day ?: return false
        notes.removeAll { it.id == id }
        dropLines(fromDays = true) { id in it.notes }
        clearBriefs(day)
        return true
    }

    fun clear(): Boolean {
        if (notes.isEmpty() && days.isEmpty() && weeks.isEmpty() && months.isEmpty()) return false
        notes.clear()
        days.clear()
        weeks.clear()
        months.clear()
        return true
    }

    companion object {
        /** The Monday of the week in which this day falls (epoch day; 1970-01-01 was Thursday). */
        fun weekOf(day: Long): Long = day - Math.floorMod(day + 3, 7L)

        /** The first day of the month (epoch day). */
        fun monthOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()

        /** Which month is counted in this week (for Monday): the month ending (Sunday). */
        fun monthOfWeek(week: Long): Long = monthOf(week + 6)

        /**
         * The actual number of days in this month (given as the first day) is counted as Monday in the first week, and the Sunday in the last week.
         * So the beginning of the month may include the last few days of the previous month, and the last few days of the month (which ends in the next month) to count into next month.
         */
        fun monthCover(month: Long): LongRange {
            val next = java.time.LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay()
            val lastWeek = weekOf(next - 1).let { if (it + 6 < next) it else it - 7 }
            return weekOf(month)..lastWeek + 6
        }
    }
}
