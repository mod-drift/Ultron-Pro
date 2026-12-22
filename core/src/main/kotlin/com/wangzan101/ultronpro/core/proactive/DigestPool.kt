package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * One-sentence summary (level 1): Which App, which day (the epoch day of the local date, take the latest day in the notification it is based on), from what time to what time the notification it is based on,
 * There are several paragraphs; [title] is the common session name of these paragraphs (only if they are the same, taken from the notification itself, not given by the model); [text] is the sentence written by the model (verified).
 * The original text of the notice is not saved.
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
    /** When did this sentence come down: the sentence that was written after the day was finished (the last night's notice was only released after the lock was lifted) and the day was rewritten? */
    val madeAtMs: Long = 0,
)

/**
 * A sentence that summarizes the day, week, and month, along with where it comes from (write it all the way down, and when you delete any of the following, delete the sentence):
 * [notes] is the ID of the segmented summary it is based on (only the ones that are still there: cross it out after the segmented summary expires and is deleted), [apps] is the apps from which those sentences come,
 * [days] is the day of the day it is based on (only available for sentences of week and month summary), [weeks] is the week of the week it is based on (only available for sentences of month summary).
 */
@Serializable
data class DigestLine(
    val text: String,
    val notes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val days: List<Long> = emptyList(),
    val weeks: List<Long> = emptyList(),
)

/** Weekly summary (level 3), monthly summary (level 4). */
enum class SpanKind { Week, Month }

/**
 * Summary of week or month. [start] is Monday of this week and the first of this month (the epoch day of the local date).
 * [partial] is what users want for true before it's over, and then they'll redo it; [inputCount] is done with a few words.
 * [leftOut]: There are too many sentences at the next level, which cannot be put in one request. There are a few sentences that are not put in - this is not written according to all, it must be mentioned when giving tasks or showing it to users.
 */
@Serializable
data class SpanDigest(
    val start: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val inputCount: Int = 0,
    val leftOut: Int = 0,
    /** A one-sentence summary of this section (model and sentence are given together, see [DayDigest.brief]); no is empty. */
    val brief: String = "",
    /** The summary is written according to the sentences of which apps (see [DayDigest.briefApps]). */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the summary of the week (this month): it was just a mark, saying "Don't do it again." See [DigestPool.deleteSpan]. */
    val removed: Boolean = false,
)

/** The sentence in the weekly monthly summary request: [from] is the day it is summarized from which day (week) and week (monthly). */
class SpanInput(val from: Long, val line: DigestLine)

/**
 * The day of the day is summed up (2 level). [partial] is the "to date" user wants for true before the day is over, and after that, a complete copy is rewritten;
 * [noteCount] is to put a few sentences into the segmented summary of the request when doing it. [leftOut]: There are too many sentences on this day, and I can’t put them all in one request. There are a few sentences that I didn’t put in——
 * This one is not exactly the same as the one that was written on the day (the "complete" is just saying that it's over), but it's a task, a user's view; it's a gap that's taken on the week and month together.
 */
@Serializable
data class DayDigest(
    val day: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val noteCount: Int = 0,
    val leftOut: Int = 0,
    /**
     * A one-sentence summary of this part: The model and sentence are given together, for indexing on the page, and no tasks are given. It refers to all the sentences in this part, not to any specific sentence.
     * So as long as a sentence is deleted in this copy (the thing it is based on is deleted, an app is cleared), the summary will be cleared together - if it is left, the deleted things will still be in the summary;
     * When deleting a sentence summary, deleting a day (week) summary, or clearing an app, all the summaries for that day will also be cleared (see [DigestPool.clearBriefs]).
     * If not, it is empty (the model is not given, unqualified, and cleared).
     */
    val brief: String = "",
    /**
     * The overview is based on the sentence of which App: All sentences sent to the model are from App, not just the ones that were saved. Some App is cleared on it and it is recognized that it is..
     * The App mentioned in the saved sentences is not enough: the model is written too much, and the App may be mentioned in the few sentences that are not saved, and the summary is mentioned; only a few days are left for segmented summary.
     * There is no way to check which apps were used on this day from them later. Empty without an overview.
     */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the day in summary: it was just a mark (no sentence), and it was "no more auto-doing". See [DigestPool.deleteDay]. */
    val removed: Boolean = false,
)

/** How the messages of the day are summarized and saved. */
@Serializable
data class DigestData(
    val version: Int = 1,
    val notes: List<DigestNote> = emptyList(),
    val days: List<DayDigest> = emptyList(),
    val weeks: List<SpanDigest> = emptyList(),
    val months: List<SpanDigest> = emptyList(),
)

/**
 * The message of the day sums up what is saved: pure logic, not the security of the thread (for the ProactiveRuntime serial coup).
 * Sentences summarized by segments (level 1) are only added, not rewritten, and remain [LearnTuning.NOTES_KEEP_DAYS] days;
 * The daily summary (Level 2) is one copy per day, leaving [LearnTuning.DAYS_KEEP] days; the weekly summary (Level 3) is one copy per week, leaving [LearnTuning.WEEKS_KEEP_DAYS] days;
 * Monthly Summary (Level 4) One copy per month, leaving [LearnTuning.MONTHS_KEEP_DAYS] days. After completing the work at the previous level, the work at the next level will not be deleted: it can still be found when checking.
 *
 * For each level, only the sentences from the first level are taken as input (summarization for the day is used for the week, and summary is used for the week for the month), and it is only done after that period of time has passed; later the next level is redone, and the previous level is redone.
 * A week is from Monday to Sunday; a week is included in the month in which it ends (Sunday).
 *
 * Delete and upload: when deleting a segmented summary, a daily summary of a day, a weekly summary, or clearing an app, the sentences based on it in the above levels will also be removed.
 * (The combined sentence still contains what it says). Those deleted after expiration will not be uploaded: the purpose of moving up to one level is to keep them longer than those at the next level.
 *
 * Delete and then do not automatically: after the user deletes the sum of one day, one week, one month, there is a "deleted" mark (no sentence), and then it is not owed,
 * New sentences or lower ones are not done automatically; only users themselves need to do it again "to this day" (and then the mark is gone).
 * The mark is treated as if it is not there: readers ([days], [day], [spans], [span]) cannot see it, and the upper level does not use it as input or redo it.
 * Marks remain as long as that level of summary; cleared when all are cleared.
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

    /** Summary of the day for each day, new ones first (those deleted by the user are not counted). */
    fun days(): List<DayDigest> = days.values.filter { !it.removed }.sortedByDescending { it.day }

    fun day(day: Long): DayDigest? = days[day]?.takeIf { !it.removed }

    /** The day was taken from the user and the day was taken (the page is to say "Deleted, not automatically"). */
    fun removedDays(): Set<Long> = days.values.filter { it.removed }.mapTo(HashSet()) { it.day }

    /** Whether the daily summary of this day has been deleted by the user (it will no longer be done automatically). */
    fun dayRemoved(day: Long): Boolean = days[day]?.removed == true

    /** The week (months) that the user deleted was summed up (page is to say "Deleted, not automatically"). */
    fun removedSpans(kind: SpanKind): Set<Long> = store(kind).values.filter { it.removed }.mapTo(HashSet()) { it.start }

    /**
     * The first day of the day, before the [today], before the break, when [settled] recognized, should be taken together, as long as it is not yet fully integrated
     * Or after finishing the complete copy, I wrote down new sentences for that day (when unlocking, I first summarized yesterday, and then added last night’s notice: I have to redo it, otherwise those sentences will not be included in any copy).
     * [settled] Tells whether all the notifications for this day have been summarized in sections (if there are any that have not been done, please wait, otherwise they will be summarized for half a day). None is null.
     */
    fun dueDay(today: Long, settled: (Long) -> Boolean): Long? = notes.asSequence().map { it.day }.distinct().sorted()
        .firstOrNull { it < today && needsDigest(it) && settled(it) }

    private fun needsDigest(day: Long): Boolean {
        val d = days[day] ?: return true
        // User deleted: no more auto-doing
        if (d.removed) return false
        return d.partial || notes.any { it.day == day && it.madeAtMs > d.madeAtMs }
    }

    /**
     * Sentences for the day issued to level 2: oldest to newest, up to [LearnTuning.DAY_NOTES_MAX] sentences. If there are more, each App will be taken in turn, and each App will keep the new one first:
     * Don’t let a talkative app squeeze out the whole day’s work from other apps (just the last few sentences, the whole morning’s work is gone). Those not put in are counted by [setDay].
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
     * Write down the summary of the day and replace the original one for that day. [input] are the sentences sent out (the subscript corresponds to [NoteSignal.entries]).
     * I don’t remember a single word (I’ve done it this day and there’s nothing worth saying).
     */
    fun setDay(day: Long, input: List<DigestNote>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // If there is something in the sentence that is based on that is no longer there (the App was cleared when the request was in progress): the entire sentence is not required. It is not enough to just cross it out of the evidence;
            // The sentence's still in the text about the App
            if (cited.isEmpty() || l.text.isBlank() || cited.any { it.id !in alive }) null
            else DigestLine(l.text, cited.map { it.id }, cited.map { it.packageName }.distinct())
        }
        // It's not done earlier than the last sentence on which it is based: otherwise it's "new sentence"
        days[day] = DayDigest(
            day, maxOf(nowMs, input.maxOfOrNull { it.madeAtMs } ?: 0), out, partial, input.size,
            leftOut = (notes.count { it.day == day } - input.size).coerceAtLeast(0),
            // The sentence sent contains a request for deletion while travelling: the summary is written in full, and probably the sentence deleted — even if there is a few words left
            // (The model was written too much, and it was quoted in the few sentences that were not saved, and the summary was also mentioned), and no need
            brief = if (input.all { it.id in alive }) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.map { it.packageName }.distinct()) }
    }

    // ---- Weekly summary (level 3), monthly summary (level 4) ----

    private fun store(kind: SpanKind) = if (kind == SpanKind.Week) weeks else months

    /** Summary of each week (month), new ones first (those deleted by the user are not counted). */
    fun spans(kind: SpanKind): List<SpanDigest> = store(kind).values.filter { !it.removed }.sortedByDescending { it.start }

    fun span(kind: SpanKind, start: Long): SpanDigest? = store(kind)[start]?.takeIf { !it.removed }

    /** The next one: which day (which week) and when, is it "until now" and the sentence in it, and what it did, is missing. */
    private class Lower(val key: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestLine>, val leftOut: Int)

    /**
     * The ones at the next level of this week (this month): daily summary of each day of the week, weekly summary of each week of the month (ending in this month); from old to new.
     * The user deleted the words: "the wrong entry, not "the bottom of the finish", and the time it was not "the bottom of the top".
     */
    private fun lower(kind: SpanKind, start: Long): List<Lower> = when (kind) {
        SpanKind.Week -> days.values.filter { !it.removed && weekOf(it.day) == start }.sortedBy { it.day }.map { Lower(it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        SpanKind.Month -> weeks.values.filter { !it.removed && monthOfWeek(it.start) == start }.sortedBy { it.start }.map { Lower(it.start, it.madeAtMs, it.partial, it.lines, it.leftOut) }
    }

    /** Complete completion time of the next level (not one copy is empty): whether there is a previous level and whether it needs to be redone, only the complete one is viewed. */
    private fun settledLower(kind: SpanKind, start: Long): List<Long> = lower(kind, start).filter { !it.partial }.map { it.madeAtMs }

    /** This week (this month) is not a week (re)does it: the lower level is complete, which is not yet, is only "to this day" or is then repeated at the lower level. */
    private fun needsSpan(kind: SpanKind, start: Long): Boolean {
        val made = settledLower(kind, start)
        if (made.isEmpty()) return false
        val d = store(kind)[start] ?: return true
        // User deleted: no more auto-doing
        if (d.removed) return false
        return d.partial || made.any { it > d.madeAtMs }
    }

    /** The day is still to be summed up (with sentences that are incomplete or new ones that are completed). */
    private fun dayOwed(day: Long): Boolean = notes.any { it.day == day } && needsDigest(day)

    /** This week still owes the weekly summary: it needs to be done (re), or there are still days that owe the daily summary (it will be done this week after it is completed). */
    private fun weekOwed(week: Long): Boolean = needsSpan(SpanKind.Week, week) || (week..week + 6).any(::dayOwed)

    /**
     *Which week should be done for weekly summary: [today] is the earliest week before that week and the week to be (re)done. Ask first every day this week [waitForDay]
     * (That day, does it still have to be summarised): Say it for the week to wait -- the time it's due, the time it's not done, the time it's been tried, the time it's not
     * There are still notifications that have not been summarized in sections, so please wait. [skip] He said that he had tried several times this week and it didn’t work, so he wouldn’t do it this time. None is null.
     */
    fun dueWeek(today: Long, waitForDay: (day: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisWeek = weekOf(today)
        return days.keys.asSequence().map(::weekOf).distinct().sorted().firstOrNull { w ->
            w < thisWeek && needsSpan(SpanKind.Week, w) && !skip(w) && (w..w + 6).none { waitForDay(it, dayOwed(it)) }
        }
    }

    /**
     * Which month should be used for monthly summary: [today] is the earliest month before the month where it is to be (re)done. Every week of this month (ending in this month) ask first [waitForWeek]
     * (Which week, does it still owe weekly summary): If you want to wait, don’t do it this month. [skip] I said I won’t do it this month. None is null.
     */
    fun dueMonth(today: Long, waitForWeek: (week: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisMonth = monthOf(today)
        // There's something in the week: a summary of the day, a sentence
        val known = (days.keys.asSequence() + notes.asSequence().map { it.day }).map(::weekOf).distinct().toList()
        return weeks.keys.asSequence().map(::monthOfWeek).distinct().sorted().firstOrNull { m ->
            m < thisMonth && needsSpan(SpanKind.Month, m) && !skip(m) &&
                known.none { w -> monthOfWeek(w) == m && waitForWeek(w, weekOwed(w)) }
        }
    }

    /** Should today’s summary of the day be done (re) first and then summarized upwards: There are sentences today, but there is no summary of the day, or new sentences came after finishing. */
    /**
     * The day of today, "Today" should not be taken as an automatic one.
     * Today's deleted user does not automatically return.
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
        // Today's one was deleted by the user: this week, this month, and it's not done in the same way
        if (d?.removed == true) return false
        return notes.any { it.day == today && (d == null || it.madeAtMs > d.madeAtMs) }
    }

    /**
     * Input sent to the weekly (monthly) summary: sentences from each copy of the next level, from oldest to newest in time. When [withPartial] is false, only the complete portions are required (automatically do not use half-parts as input).
     * The total number of words does not exceed [LearnTuning.SPAN_INPUT_CHARS]: if it exceeds, take each copy in turn, and keep the sentences ranked first in each copy (the next level is arranged according to importance).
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
     * Write down the summary for the week (month) and replace the original one. [input] are the sentences sent out (the subscript corresponds to [NoteSignal.entries]).
     * I don’t remember a word of it (I’ve done it, but there’s nothing worth saying). Write down each sentence to the end: which days (which weeks) it is based on, which segmented summaries, and which apps.
     */
    fun setSpan(kind: SpanKind, start: Long, input: List<SpanInput>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        // Is the sentence sent still in place: by text and App, not by whole record -- request is due in length, the sentence is crossed out of the id, and the sentence itself is unchanged
        fun there(i: SpanInput): Boolean = when (kind) {
            SpanKind.Week -> days[i.from]?.lines
            SpanKind.Month -> weeks[i.from]?.lines
        }?.any { it.text == i.line.text && it.apps == i.line.apps } == true
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // The sentence based on it is no longer there (the request was deleted while it was in transit, its app was cleared): the entire sentence is not required
            if (cited.isEmpty() || l.text.isBlank() || cited.any { !there(it) }) null
            else DigestLine(
                l.text,
                notes = cited.flatMap { it.line.notes }.distinct().filter { it in alive },
                apps = cited.flatMap { it.line.apps }.distinct(),
                days = if (kind == SpanKind.Week) cited.map { it.from }.distinct() else cited.flatMap { it.line.days }.distinct(),
                weeks = if (kind == SpanKind.Month) cited.map { it.from }.distinct() else emptyList(),
            )
        }
        // It's not earlier than any of the next ones: otherwise, it's "the next one."
        val made = maxOf(nowMs, lower(kind, start).maxOfOrNull { it.madeAtMs } ?: 0)
        // There are a few sentences in the next level, and how many sentences have been put in: the bad ones are those that cannot be put in. The things I missed when doing the next level myself are also included——
        // I'm not sure I'm gonna see the whole week
        val used = lower(kind, start).filter { partial || !it.partial }
        val available = used.sumOf { l -> l.lines.count { it.text.isNotBlank() } }
        store(kind)[start] = SpanDigest(
            start, made, out, partial, input.size,
            leftOut = (available - input.size).coerceAtLeast(0) + used.sumOf { it.leftOut },
            // And [setDay]: The sentence sent was a request that was missing while travelling (the day, the week was summed up, its App was cleared), and the summary was not
            brief = if (input.all(::there)) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.flatMap { it.line.apps }.distinct()) }
    }

    /**
     * Users delete a week (a month) summary: a "deleted" mark is left in place and no longer automatically done; the month summary is deleted from the weekly summary on the basis of its sentence.
     * If there is no such copy or it has been deleted, return false.
     */
    fun deleteSpan(kind: SpanKind, start: Long): Boolean {
        val d = store(kind)[start]?.takeIf { !it.removed } ?: return false
        store(kind)[start] = SpanDigest(start, d.madeAtMs, emptyList(), removed = true)
        if (kind == SpanKind.Week) {
            dropLines(fromDays = false) { start in it.weeks }
            // The monthly summary was cleared
            clearBriefs(start, fromDay = false)
        }
        return true
    }

    /**
     * [day] The events of this day are deleted: the summary of this day, its week, and that month are cleared, regardless of whether they have sentences that are therefore removed.
     * The summary may mention a few sentences that were written too much about the model and were not saved ([NoteDrop.OverLimit]); there is no record of such sentences, and you can only clear them together with the summary when deleting them.
     * When [fromDay] is false, only the week and month are cleared. Returns true if cleared.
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

    /** The summary is only retained when the received sentence has no missing sentence, nor no sentence at all (when the request is in progress, the entire sentence will be discarded if the basis is missing, see [setDay]). */
    private fun kept(brief: String?, stored: Int, given: Int): String = if (stored > 0 && stored == given) brief.orEmpty() else ""

    /**
     * Remove the sentences that match [gone] in the above levels: if [fromDays] is true, the summary starts from the current day, otherwise only the week and month are moved. Returns true if removed.
     * Remove the part of the sentence and the summary (see [DayDigest.brief]).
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

    /** Sentences on a certain day are sorted from oldest to newest based on the notification time. */
    fun notes(day: Long): List<DigestNote> = notes.filter { it.day == day }.sortedBy { it.fromMs }

    /**
     * Summarize and write down the sections of a batch. [entries] is the batch sent out (the subscript corresponds to [NoteSignal.entries]); App is the batch we divided, not from the model.
     * Returned and jotted down a few new sentences.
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
     * Those outside the retention period are removed ([today] is today’s epoch day). Returns true if removed. No uploading after expiration: the sentences at all levels above will be retained.
     *
     * Level four is the same algorithm: a piece of stuff from the last day it's running, and it's full of N, day by day, and the N+1 -- the sentence and the last day that the day was summed up is that day
     * Weekly summary is Sunday, monthly summary is the last day of that month. (If the monthly summary is calculated from the beginning of the month, it will be deleted nearly one month earlier than the other three levels.)
     */
    fun expire(today: Long): Boolean {
        val a = notes.removeAll { it.day < today - LearnTuning.NOTES_KEEP_DAYS }
        val b = days.keys.removeAll { it < today - LearnTuning.DAYS_KEEP }
        val c = weeks.keys.removeAll { it + 6 < today - LearnTuning.WEEKS_KEEP_DAYS }
        val d = months.keys.removeAll { lastDayOfMonth(it) < today - LearnTuning.MONTHS_KEEP_DAYS }
        // The deleted subparagraphs are summarized and removed from the basis of the sentences: they can't be deleted alone, but they're just empty space
        if (a) forgetDeadNotes()
        return a || b || c || d
    }

    /** [monthStart] The last day of that month (epoch day). */
    private fun lastDayOfMonth(monthStart: Long): Long = java.time.LocalDate.ofEpochDay(monthStart).plusMonths(1).toEpochDay() - 1

    private fun forgetDeadNotes() {
        val alive = notes.mapTo(HashSet()) { it.id }
        fun trim(lines: List<DigestLine>): List<DigestLine>? =
            if (lines.none { l -> l.notes.any { it !in alive } }) null else lines.map { l -> l.copy(notes = l.notes.filter { it in alive }) }
        for ((k, d) in days.entries.toList()) trim(d.lines)?.let { days[k] = d.copy(lines = it) }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) trim(d.lines)?.let { m[k] = d.copy(lines = it) }
    }

    /** Apps that are no longer summarized: its segmented summary is removed; the few sentences that are based on it in the daily, weekly, and monthly summaries are also removed (even if other apps are also based on it). Returns true if there are changes. */
    fun removePackages(keep: (String) -> Boolean): Boolean {
        // The days it had a sentence: even if it was not based on a sentence, the overview was cleared (see [clearBriefs])
        val touched = notes.filter { !keep(it.packageName) }.mapTo(HashSet()) { it.day }
        val a = notes.removeAll { !keep(it.packageName) }
        val b = dropLines(fromDays = true) { line -> !line.apps.all(keep) }
        var c = false
        for (day in touched) if (clearBriefs(day)) c = true
        // The subparagraphs are not available for the days that have expired: they are identified by the source of the summary
        // I don't know who wrote it. Clear the App
        fun stale(brief: String, apps: List<String>) = brief.isNotEmpty() && (apps.isEmpty() || !apps.all(keep))
        for ((k, d) in days.entries.toList()) if (stale(d.brief, d.briefApps)) { days[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) {
            if (stale(d.brief, d.briefApps)) { m[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        }
        return a || b || c
    }

    /**
     * (a) The user deletes the day of the day: a "deleted" sign is left in place and no longer automatically (even if the notification of the day is subsequently added);
     * Remove all sentences based on this day in the weekly and monthly summary. If there is no such copy or it has been deleted, false is returned.
     */
    fun deleteDay(day: Long): Boolean {
        val d = days[day]?.takeIf { !it.removed } ?: return false
        days[day] = DayDigest(day, d.madeAtMs, emptyList(), removed = true)
        dropLines(fromDays = false) { day in it.days }
        clearBriefs(day, fromDay = false)
        return true
    }

    /**
     * The user deleted a sentence and summarized it in sections. Also delete the sentences that are based on it in the summary of the day, week, and month: the merged sentence still contains what it said, and just deleting this sentence means that it has not been deleted.
     * Returns true if changed.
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
        /** Monday of the week in which this day occurs (epoch day; 1970-01-01 is Thursday). */
        fun weekOf(day: Long): Long = day - Math.floorMod(day + 3, 7L)

        /** The first day of the month where this day is located (epoch day). */
        fun monthOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()

        /** Which month does this week (given as Monday) count into: the month it ends (Sunday). */
        fun monthOfWeek(week: Long): Long = monthOf(week + 6)

        /**
         * Which days of this month (given on the 1st) are actually included in the monthly summary: Monday is included in the first week, and Sunday is included in the last week.
         * So the beginning of the month may carry the last few days of the previous month and the last days of the end of the month (that week ends next month) into the next month.
         */
        fun monthCover(month: Long): LongRange {
            val next = java.time.LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay()
            val lastWeek = weekOf(next - 1).let { if (it + 6 < next) it else it - 7 }
            return weekOf(month)..lastWeek + 6
        }
    }
}
