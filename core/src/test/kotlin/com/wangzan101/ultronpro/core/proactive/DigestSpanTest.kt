package com.wangzan101.ultronpro.core.proactive

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The part of the weekly summary (level 3) and monthly summary (level 4) in [DigestPool]: which part to do, input, write down, delete and upload, and how long to keep. */
class DigestSpanTest {
    private val utc = ZoneOffset.UTC
    private val dayMs = LearnTuning.DAY_MS
    private var n = 0
    private fun pool(data: DigestData = DigestData()) = DigestPool(data) { "d${++n}" }
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    // 2024-09-30 is Monday; this week ends at 10-06 (Sunday), which counts as October
    private val mon = day(2024, 9, 30)
    private val nextMon = mon + 7
    private val oct = day(2024, 10, 1)
    private val nov = day(2024, 11, 1)

    private val noWait = { _: Long, _: Boolean -> false }
    private val waitIfOwed = { _: Long, owed: Boolean -> owed }
    private val noSkip = { _: Long -> false }

    /** For [day], write down a few sentences to summarize in sections (notice one sentence at a time), do not summarize on the day. Return to these sentences. */
    private fun notes(p: DigestPool, day: Long, vararg texts: String, pkg: String = "com.chat", madeAt: Long = day * dayMs + 20 * 3_600_000L): List<DigestNote> {
        val before = p.all().map { it.id }.toSet()
        val entries = texts.indices.map { NoticeEntry(pkg, day * dayMs + 9 * 3_600_000L + it, "Group", "Ace", "x", keyId = "k", sig = it) }
        p.add(pkg, entries, texts.mapIndexed { i, t -> NoteSignal(listOf(i), "Sentence: $t") }, utc, nowMs = madeAt)
        return p.all().filter { it.id !in before }
    }

    /** Write down the segmented summary for [day] and make a summary for the day: one sentence segmented summary (the text is [texts]). */
    private fun dayWith(p: DigestPool, day: Long, vararg texts: String, pkg: String = "com.chat", partial: Boolean = false, madeAt: Long = day * dayMs + 23 * 3_600_000L): List<DigestNote> {
        val added = notes(p, day, *texts, pkg = pkg, madeAt = madeAt - 1)
        val input = p.dayInput(day)
        p.setDay(day, input, input.indices.map { NoteSignal(listOf(it), input[it].text.removePrefix("sentence:")) }, madeAt, partial)
        return added
    }

    private fun week(p: DigestPool, start: Long, at: Long, partial: Boolean = false, pick: (List<SpanInput>) -> List<NoteSignal> = { all -> all.indices.map { NoteSignal(listOf(it), "Week:" + all[it].line.text) } }) {
        val input = p.spanInput(SpanKind.Week, start, withPartial = partial)
        p.setSpan(SpanKind.Week, start, input, pick(input), at, partial)
    }

    @Test fun weeksRunMondayToSundayAndBelongToTheMonthTheyEndIn() {
        assertEquals(mon, DigestPool.weekOf(mon))
        assertEquals(mon, DigestPool.weekOf(mon + 6))
        assertEquals(nextMon, DigestPool.weekOf(mon + 7))
        assertEquals(mon - 7, DigestPool.weekOf(mon - 1))
        // 1970-01-01 is Thursday: its Monday is before the epoch
        assertEquals(-3L, DigestPool.weekOf(0))
        assertEquals(oct, DigestPool.monthOf(day(2024, 10, 31)))
        assertEquals(nov, DigestPool.monthOf(nov))
        // A week starting on 9-30 and ending on 10-06 is counted as October; a week starting on 10-28 and ending on 11-03 is counted as November
        assertEquals(oct, DigestPool.monthOfWeek(mon))
        assertEquals(nov, DigestPool.monthOfWeek(day(2024, 10, 28)))
    }

    // What week to do: the earliest week to be completed, to be fully summarized, not yet fully summarized; the day to be summarized is still waiting for it
    @Test fun dueWeekIsTheEarliestFinishedWeekWhoseDaysAreDone() {
        val p = pool()
        dayWith(p, mon, "Monday")
        dayWith(p, mon + 2, "Wednesday")
        dayWith(p, nextMon, "Next Monday")
        // It's not over yet
        assertNull(p.dueWeek(mon + 6, waitIfOwed, noSkip))
        assertEquals(mon, p.dueWeek(nextMon, waitIfOwed, noSkip))
        // Fridays are not yet a day of wrapping up: wait; wait; do it
        notes(p, mon + 4, "Friday")
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        assertEquals(mon, p.dueWeek(nextMon, noWait, noSkip))
        // Caller can call it waiting
        assertNull(p.dueWeek(nextMon, { d, _ -> d == mon + 5 }, noSkip))
        assertNull(p.dueWeek(nextMon, noWait) { it == mon })
        // After finishing, it’s the next week’s turn (if it’s over)
        week(p, mon, at = nextMon * dayMs)
        assertNull(p.dueWeek(nextMon + 6, noWait, noSkip))
        assertEquals(nextMon, p.dueWeek(nextMon + 7, noWait, noSkip))
    }

    // After the week was completed, it was re-sumed on the day of the day (after receipt of notification): this week was focused on once and only once
    @Test fun aWeekIsRedoneWhenOneOfItsDaysIsRedoneLater() {
        val p = pool()
        dayWith(p, mon, "Monday")
        week(p, mon, at = nextMon * dayMs)
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        p.setDay(mon, p.dayInput(mon), listOf(NoteSignal(listOf(0), "We're gonna redo Monday")), nextMon * dayMs + 5, partial = false)
        assertEquals(mon, p.dueWeek(nextMon, waitIfOwed, noSkip))
        week(p, mon, at = nextMon * dayMs + 9)
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        assertEquals(listOf("Week: Monday for re-engineering"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
        // The time to do it is no earlier than the next level: even if the clock is set back, it will not be redone all the time
        p.setDay(mon, p.dayInput(mon), emptyList(), nextMon * dayMs + 100, partial = false)
        week(p, mon, at = 5)
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        assertEquals(nextMon * dayMs + 100, p.span(SpanKind.Week, mon)!!.madeAtMs)
    }

    // "To now": auto-made without half-day summary as input; after a week, the week-by-week summary is to be re-completed
    @Test fun partialsAreOnlyForTheUserAndAreRedoneOnceThePeriodEnds() {
        val p = pool()
        dayWith(p, mon, "Monday")
        dayWith(p, mon + 1, "Tuesday until now", partial = true)
        assertEquals(listOf("Monday"), p.spanInput(SpanKind.Week, mon, withPartial = false).map { it.line.text })
        assertEquals(listOf(mon to "Monday", mon + 1 to "Tuesday until now"), p.spanInput(SpanKind.Week, mon, withPartial = true).map { it.from to it.line.text })
        week(p, mon, at = (mon + 1) * dayMs + 1, partial = true)
        assertTrue(p.span(SpanKind.Week, mon)!!.partial)
        assertEquals(2, p.span(SpanKind.Week, mon)!!.inputCount)
        // This week is still due until Tuesday's over
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        p.setDay(mon + 1, p.dayInput(mon + 1), listOf(NoteSignal(listOf(0), "Tuesday's complete")), (mon + 2) * dayMs, partial = false)
        assertEquals(mon, p.dueWeek(nextMon, waitIfOwed, noSkip))
        // Only half a day is a week: nothing can be done automatically
        val q = pool()
        dayWith(q, mon, "Until now", partial = true)
        assertNull(q.dueWeek(nextMon, noWait, noSkip))
    }

    // Inputs are too long: they are taken in rotation every day and keep the sentences in front instead of the first few days
    @Test fun longInputKeepsTheFirstLinesOfEveryDay() {
        val p = pool()
        val long = "Long".repeat(280)
        for (d in 0 until 7) dayWith(p, mon + d, *(0 until 15).map { "$d-$it$long" }.toTypedArray())
        val input = p.spanInput(SpanKind.Week, mon, withPartial = false)
        assertTrue(input.sumOf { it.line.text.length } <= LearnTuning.SPAN_INPUT_CHARS)
        val perDay = input.groupBy { it.from }.mapValues { it.value.size }
        assertEquals((0 until 7).map { mon + it }.toSet(), perDay.keys)
        assertTrue(perDay.toString(), perDay.values.max() - perDay.values.min() <= 1)
        // Every day, it's in front of the table. It's in the sky, in the order
        assertEquals(input.map { it.from }, input.map { it.from }.sorted())
        assertTrue(input.filter { it.from == mon }.mapIndexed { i, l -> l.line.text.startsWith("0-$i") }.all { it })
        // Release all when it is not long
        val q = pool()
        dayWith(q, mon, "a", "b", "c")
        assertEquals(3, q.spanInput(SpanKind.Week, mon, withPartial = false).size)
    }

    // Each sentence that is summed up on a week-by-week basis is taken down to the bottom: which days, which subparagraphs are summed up, which App
    @Test fun weekLinesKeepTheirGroundsAllTheWayDown() {
        val p = pool()
        val a = dayWith(p, mon, "Monday's chat")
        val b = dayWith(p, mon + 2, "Wednesday's mail", pkg = "com.mail")
        val input = p.spanInput(SpanKind.Week, mon, withPartial = false)
        p.setSpan(SpanKind.Week, mon, input, listOf(NoteSignal(listOf(0, 1), "Two days together"), NoteSignal(listOf(9), "It's not true"), NoteSignal(listOf(1), " ")), 77, partial = false)
        val w = p.span(SpanKind.Week, mon)!!
        assertEquals(
            listOf(DigestLine("Two days together", notes = (a + b).map { it.id }, apps = listOf("com.chat", "com.mail"), days = listOf(mon, mon + 2))),
            w.lines,
        )
        assertEquals(2, w.inputCount)
        assertEquals(listOf(mon), p.spans(SpanKind.Week).map { it.start })
        assertEquals(p.data(), pool(p.data()).data())
        // The request was deleted on Wednesday (the subsumed paragraph on which it was based was deleted by the user): the entire sentence that fits it is deleted
        p.delete(b.single().id)
        p.setSpan(SpanKind.Week, mon, input, listOf(NoteSignal(listOf(0, 1), "Two days together"), NoteSignal(listOf(0), "Monday")), 78, partial = false)
        assertEquals(listOf("Monday"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
    }

    /** Two weeks, each with a weekly summary, and then combined into a monthly summary for October (each sentence has a weekly summary). */
    private fun twoWeeksAndAMonth(p: DigestPool): Pair<List<DigestNote>, List<DigestNote>> {
        val first = dayWith(p, mon, "First week of chatting") + dayWith(p, mon + 1, "First week of the mail", pkg = "com.mail")
        val second = dayWith(p, nextMon, "The second week of chat")
        week(p, mon, at = nextMon * dayMs)
        week(p, nextMon, at = (nextMon + 7) * dayMs)
        val input = p.spanInput(SpanKind.Month, oct, withPartial = false)
        p.setSpan(SpanKind.Month, oct, input, input.indices.map { NoteSignal(listOf(it), "Month:" + input[it].line.text) } +
            NoteSignal(input.indices.toList(), "Month: Three things come together"), nov * dayMs, partial = false)
        return first to second
    }

    // Monthly summary: input is a weekly summary of the weeks ending this month; each sentence is marked by which weeks, days, sub-paragraphs, App
    @Test fun monthLinesAreBuiltFromTheWeeksThatEndInTheMonth() {
        val p = pool()
        val (first, second) = twoWeeksAndAMonth(p)
        val m = p.span(SpanKind.Month, oct)!!
        assertEquals(listOf("Month: Week: First week of chatting", "Month: Week: First week of the mail", "Month: Week: Second week of chatting", "Month: Three things come together"), m.lines.map { it.text })
        assertEquals(DigestLine("Month: Week: First week of the mail", notes = listOf(first[1].id), apps = listOf("com.mail"), days = listOf(mon + 1), weeks = listOf(mon)), m.lines[1])
        val all = m.lines[3]
        assertEquals(listOf(mon, nextMon), all.weeks)
        assertEquals(listOf(mon, mon + 1, nextMon), all.days)
        assertEquals((first + second).map { it.id }, all.notes)
        assertEquals(listOf("com.chat", "com.mail"), all.apps)
        assertEquals(p.data(), pool(p.data()).data())
    }

    // What month to do: the first month after the end, with a full week, and a full month, which is not yet complete; it is still waiting for the week to be summed up
    @Test fun dueMonthWaitsForItsWeeks() {
        val p = pool()
        dayWith(p, mon, "First week")
        dayWith(p, nextMon, "About the second week")
        week(p, mon, at = nextMon * dayMs)
        // October's not over yet
        assertNull(p.dueMonth(day(2024, 10, 31), waitIfOwed, noSkip))
        // Week 2 is still pending: wait; wait
        assertNull(p.dueMonth(nov, waitIfOwed, noSkip))
        assertEquals(oct, p.dueMonth(nov, noWait, noSkip))
        assertNull(p.dueMonth(nov, noWait) { it == oct })
        week(p, nextMon, at = (nextMon + 7) * dayMs)
        assertEquals(oct, p.dueMonth(nov, waitIfOwed, noSkip))
        // There's only one sentence in the month, and the day is not yet summed up: wait
        notes(p, nextMon + 7, "About the third week")
        assertNull(p.dueMonth(nov, waitIfOwed, noSkip))
        assertEquals(oct, p.dueMonth(nov, noWait, noSkip))
        val input = p.spanInput(SpanKind.Month, oct, withPartial = false)
        p.setSpan(SpanKind.Month, oct, input, emptyList(), nov * dayMs, partial = false)
        assertNull(p.dueMonth(nov, noWait, noSkip))
        // Redo it a week later: redo it this month
        week(p, mon, at = nov * dayMs + 5)
        assertEquals(oct, p.dueMonth(nov, noWait, noSkip))
    }

    // Delete upload: delete a sentence summation and remove all sentences based on it at all levels; nothing else
    @Test fun deletingANoteRemovesEveryLineBuiltOnIt() {
        val p = pool()
        val (first, _) = twoWeeksAndAMonth(p)
        assertTrue(p.delete(first[1].id))
        assertTrue(p.day(mon + 1)!!.lines.isEmpty())
        assertEquals(listOf("WEEK: First week talking"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
        assertEquals(listOf("Month: Week: First week of chatting", "Month: Week: Second week of chatting"), p.span(SpanKind.Month, oct)!!.lines.map { it.text })
        // Do not redo it (no redoing at the next level)
        assertNull(p.dueWeek(nov, waitIfOwed, noSkip))
        assertNull(p.dueMonth(nov + 31, waitIfOwed, noSkip))
    }

    // Delete the day of the day: the week and month are based on the day; the week is based on the day; the month is based on the month
    @Test fun deletingADayOrAWeekRemovesTheLinesAbove() {
        val p = pool()
        twoWeeksAndAMonth(p)
        assertTrue(p.deleteDay(mon))
        assertEquals(listOf("WEEK: First week of the mail"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
        assertEquals(listOf("Month: Week: First week of the mail", "Month: Week: Second week of chatting"), p.span(SpanKind.Month, oct)!!.lines.map { it.text })
        assertTrue(p.deleteSpan(SpanKind.Week, nextMon))
        assertNull(p.span(SpanKind.Week, nextMon))
        assertEquals(listOf("Month: Week: First week of the mail"), p.span(SpanKind.Month, oct)!!.lines.map { it.text })
        assertFalse(p.deleteSpan(SpanKind.Week, nextMon))
        assertTrue(p.deleteSpan(SpanKind.Month, oct))
        assertTrue(p.spans(SpanKind.Month).isEmpty())
        // The moon is not going to fit the bottom
        assertEquals(1, p.spans(SpanKind.Week).size)
    }

    // Clear some App:-based sentences
    @Test fun purgingAnAppReachesEveryLevel() {
        val p = pool()
        twoWeeksAndAMonth(p)
        assertTrue(p.removePackages { it != "com.mail" })
        assertEquals(listOf("WEEK: First week talking"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
        assertEquals(listOf("Month: Week: First week of chatting", "Month: Week: Second week of chatting"), p.span(SpanKind.Month, oct)!!.lines.map { it.text })
        assertFalse(p.removePackages { it != "com.mail" })
        assertTrue(p.clear())
        assertTrue(p.spans(SpanKind.Week).isEmpty() && p.spans(SpanKind.Month).isEmpty())
    }

    // The expiry date is not uploaded: the following expiration date is deleted, the sentence above is retained (only the missing subparagraphs are not taken into account) and is not reworked accordingly; there are time limits at all levels
    @Test fun expiryDoesNotTravelUpward() {
        val p = pool()
        twoWeeksAndAMonth(p)
        assertTrue(p.expire(nextMon + LearnTuning.NOTES_KEEP_DAYS + 1))
        assertTrue(p.all().isEmpty())
        assertEquals(4, p.span(SpanKind.Month, oct)!!.lines.size)
        assertTrue((p.days().flatMap { it.lines } + p.spans(SpanKind.Week).flatMap { it.lines } + p.spans(SpanKind.Month).flatMap { it.lines }).all { it.notes.isEmpty() })
        assertTrue(p.expire(nextMon + LearnTuning.DAYS_KEEP + 1))
        assertTrue(p.days().isEmpty())
        assertEquals(2, p.spans(SpanKind.Week).size)
        assertNull(p.dueWeek(nextMon + 100, waitIfOwed, noSkip))
        assertNull(p.dueMonth(nextMon + 100, waitIfOwed, noSkip))
        // Weeks are calculated by the day it ends, and WEEKS_KEEP_DAYS days; month is calculated by the last day of the month, and MONTHS_KEEP_DAYS days
        assertFalse(p.expire(mon + 6 + LearnTuning.WEEKS_KEEP_DAYS))
        assertTrue(p.expire(mon + 6 + LearnTuning.WEEKS_KEEP_DAYS + 1))
        assertEquals(listOf(nextMon), p.spans(SpanKind.Week).map { it.start })
        assertTrue(p.expire(nextMon + 6 + LearnTuning.WEEKS_KEEP_DAYS + 1))
        assertEquals(4, p.span(SpanKind.Month, oct)!!.lines.size)
        val octEnd = java.time.LocalDate.ofEpochDay(oct).plusMonths(1).toEpochDay() - 1
        assertFalse(p.expire(octEnd + LearnTuning.MONTHS_KEEP_DAYS))
        assertTrue(p.expire(octEnd + LearnTuning.MONTHS_KEEP_DAYS + 1))
        assertTrue(p.spans(SpanKind.Month).isEmpty())
    }

    // Before we go up, should we start (re)writing today: there are sentences today, but not, or new sentences after they're finished?
    @Test fun todayIsStaleWhenNotesCameAfterItsDigest() {
        val p = pool()
        assertFalse(p.todayStale(mon))
        notes(p, mon, "It's about this morning", madeAt = 100)
        assertTrue(p.todayStale(mon))
        p.setDay(mon, p.dayInput(mon), listOf(NoteSignal(listOf(0), "Until now")), 200, partial = true)
        assertFalse(p.todayStale(mon))
        notes(p, mon, "This afternoon", madeAt = 300)
        assertTrue(p.todayStale(mon))
    }

    // Old version saved (no weeks, months, sentences without days, weeks): read it all the same
    @Test fun olderFilesStillDecode() {
        val old = """{"version":1,"notes":[],"days":[{"day":$mon,"madeAtMs":5,"lines":[{"text":"Old sentence.","notes":["d1"],"apps":["com.chat"]}],"noteCount":1}]}"""
        val data = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(DigestData.serializer(), old)
        val p = pool(data)
        assertEquals(DigestLine("Old sentence", listOf("d1"), listOf("com.chat")), p.day(mon)!!.lines.single())
        assertTrue(p.spans(SpanKind.Week).isEmpty())
        assertEquals(mon, p.dueWeek(nextMon, waitIfOwed, noSkip))
    }

    // The request is in the process of being summarized, and the sequence is being deleted (id is being crossed from the sentence): the sentence itself is still in place, and the result is as it is, it cannot be lost as a whole
    @Test fun notesExpiringDuringARequestDoNotDropTheResult() {
        val p = pool()
        dayWith(p, mon, "Monday")
        val input = p.spanInput(SpanKind.Week, mon, withPartial = false)
        assertTrue(p.expire(mon + LearnTuning.NOTES_KEEP_DAYS + 1))
        assertTrue(p.day(mon)!!.lines.single().notes.isEmpty())
        p.setSpan(SpanKind.Week, mon, input, listOf(NoteSignal(listOf(0), "Monday")), 5, partial = false)
        val line = p.span(SpanKind.Week, mon)!!.lines.single()
        assertEquals("Monday", line.text)
        assertTrue(line.notes.isEmpty())
        assertEquals(listOf(mon), line.days)
    }

    // Months are the actual day of the week, from Monday, the first week of the week, to Sunday of the last week of the week
    @Test fun aMonthCoversTheWeeksThatEndInIt() {
        // October 2024: 10-01 is a Tuesday, and its week starts from 9-30; 10-31 is a Thursday, and its week ends on 11-03, which counts as November, so October is managed from 10-27
        assertEquals(day(2024, 9, 30)..day(2024, 10, 27), DigestPool.monthCover(oct))
        // 11-30 is Saturday, and the week ends on 12-01, so it counts as December: November lasts until 11-24
        assertEquals(day(2024, 10, 28)..day(2024, 11, 24), DigestPool.monthCover(nov))
        // The end of the month is Sunday: the end of the month; the first is Monday: starting on the first
        assertEquals(day(2025, 8, 31), DigestPool.monthCover(day(2025, 8, 1)).last)
        assertEquals(day(2025, 9, 1), DigestPool.monthCover(day(2025, 9, 1)).first)
        // Every day falls in exactly a month, and it's consistent with monthOfWeek
        for (d in day(2024, 1, 1)..day(2026, 12, 31)) {
            val m = DigestPool.monthOfWeek(DigestPool.weekOf(d))
            assertTrue("$d", d in DigestPool.monthCover(m))
        }
    }

    // ---- If deleted, it will no longer be done automatically ----

    // Delete the day of the day: the reader can't see it; it has a sentence and then a new sentence, and it doesn't do it automatically; it's still there
    @Test fun aDeletedDayIsNotMadeAgain() {
        val p = pool()
        dayWith(p, mon, "Monday")
        assertTrue(p.deleteDay(mon))
        assertFalse(p.deleteDay(mon))
        assertNull(p.day(mon))
        assertTrue(p.days().isEmpty())
        assertTrue(p.dayRemoved(mon))
        assertEquals(1, p.notes(mon).size)
        assertNull(p.dueDay(mon + 1) { true })
        // Later, I received the notification of this day and wrote it into a sentence.
        notes(p, mon, "- Later", madeAt = (mon + 1) * dayMs + 5)
        assertNull(p.dueDay(mon + 1) { true })
        val back = pool(p.data())
        assertNull(back.dueDay(mon + 1) { true })
        assertTrue(back.dayRemoved(mon) && back.days().isEmpty())
        // There was nothing to delete that day that I didn't do
        assertFalse(p.deleteDay(mon + 3))
        // The user wants it again: make it, mark it's gone; it's "to now" and then it's finished
        p.setDay(mon, p.dayInput(mon), listOf(NoteSignal(listOf(0), "Re-inform")), (mon + 1) * dayMs + 9, partial = true)
        assertFalse(p.dayRemoved(mon))
        assertEquals(listOf("Re-inform"), p.day(mon)!!.lines.map { it.text })
        assertEquals(mon, p.dueDay(mon + 1) { true })
    }

    // The day that was deleted was not for the week in question: not because it was remade, but because it was the week that was left, it was not written "doed, had nothing."
    @Test fun aDeletedDayIsInvisibleToItsWeek() {
        val p = pool()
        dayWith(p, mon, "Monday")
        dayWith(p, mon + 2, "Wednesday")
        week(p, mon, at = nextMon * dayMs)
        assertTrue(p.deleteDay(mon + 2))
        assertEquals(listOf("Monday"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        assertEquals(listOf("Monday"), p.spanInput(SpanKind.Week, mon, withPartial = true).map { it.line.text })
        // The request was deleted on the day of the journey: based on its sentence, it was not written back
        val q = pool()
        dayWith(q, mon, "Monday")
        dayWith(q, mon + 2, "Wednesday")
        val input = q.spanInput(SpanKind.Week, mon, withPartial = false)
        q.deleteDay(mon + 2)
        q.setSpan(SpanKind.Week, mon, input, listOf(NoteSignal(listOf(0, 1), "It's a two-day meeting"), NoteSignal(listOf(0), "Monday")), nextMon * dayMs, partial = false)
        assertEquals(listOf("Monday"), q.span(SpanKind.Week, mon)!!.lines.map { it.text })
        // The only day of the week has been deleted: there is nothing to do this week and nothing to owe
        val r = pool()
        dayWith(r, mon, "Monday")
        r.deleteDay(mon)
        assertNull(r.dueWeek(nextMon, waitIfOwed, noSkip))
        assertTrue(r.spanInput(SpanKind.Week, mon, withPartial = true).isEmpty())
        assertTrue(r.spans(SpanKind.Week).isEmpty())
    }

    // Delete the week-week summary: no more auto-dating -- even then the day it was re-collected; it was still there; the user came back once more
    @Test fun aDeletedWeekIsNotMadeAgain() {
        val p = pool()
        dayWith(p, mon, "Monday")
        week(p, mon, at = nextMon * dayMs)
        assertTrue(p.deleteSpan(SpanKind.Week, mon))
        assertFalse(p.deleteSpan(SpanKind.Week, mon))
        assertNull(p.span(SpanKind.Week, mon))
        assertTrue(p.spans(SpanKind.Week).isEmpty())
        assertEquals(setOf(mon), p.removedSpans(SpanKind.Week))
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        // The next level will be redone later
        p.setDay(mon, p.dayInput(mon), listOf(NoteSignal(listOf(0), "We're gonna redo Monday")), nextMon * dayMs + 50, partial = false)
        assertNull(p.dueWeek(nextMon, waitIfOwed, noSkip))
        val back = pool(p.data())
        assertNull(back.dueWeek(nextMon, waitIfOwed, noSkip))
        assertEquals(setOf(mon), back.removedSpans(SpanKind.Week))
        // There's nothing to delete from the weekly summary that's never done
        assertFalse(p.deleteSpan(SpanKind.Week, nextMon))
        // The user wants it again
        week(p, mon, at = nextMon * dayMs + 60, partial = true)
        assertTrue(p.removedSpans(SpanKind.Week).isEmpty())
        assertEquals(listOf("Week: Monday for re-engineering"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
    }

    // The week that was deleted was not for the month summary: the month summary did not wait for it, did not enter it, not because it was remade; the month summary that was deleted was not automatically done
    @Test fun aDeletedWeekIsInvisibleToItsMonthAndADeletedMonthStaysDeleted() {
        val p = pool()
        twoWeeksAndAMonth(p)
        assertTrue(p.deleteSpan(SpanKind.Week, nextMon))
        assertEquals(listOf("Month: Week: First week of chatting", "Month: Week: First week of the mail"), p.span(SpanKind.Month, oct)!!.lines.map { it.text })
        assertNull(p.dueMonth(nov, waitIfOwed, noSkip))
        assertEquals(listOf(mon, mon), p.spanInput(SpanKind.Month, oct, withPartial = true).map { it.from })
        // When the monthly summary is not done: the week it was deleted won't keep it waiting
        val q = pool()
        dayWith(q, mon, "First week")
        dayWith(q, nextMon, "About the second week")
        week(q, mon, at = nextMon * dayMs)
        week(q, nextMon, at = (nextMon + 7) * dayMs)
        q.deleteSpan(SpanKind.Week, nextMon)
        assertEquals(oct, q.dueMonth(nov, waitIfOwed, noSkip))
        assertEquals(listOf("WEEK: First week"), q.spanInput(SpanKind.Month, oct, withPartial = false).map { it.line.text })
        // The only week in a month was deleted: nothing to do this month, not to be remembered as "doing, nothing."
        val r = pool()
        dayWith(r, mon, "First week")
        week(r, mon, at = nextMon * dayMs)
        r.deleteSpan(SpanKind.Week, mon)
        assertNull(r.dueMonth(nov, noWait, noSkip))
        assertTrue(r.spanInput(SpanKind.Month, oct, withPartial = true).isEmpty())
        // Delete the month summary: redoing it later in the week is no longer automatic; read it back
        assertTrue(p.deleteSpan(SpanKind.Month, oct))
        assertEquals(setOf(oct), p.removedSpans(SpanKind.Month))
        week(p, mon, at = nov * dayMs + 5)
        assertNull(p.dueMonth(nov, noWait, noSkip))
        assertNull(pool(p.data()).dueMonth(nov, noWait, noSkip))
        assertTrue(p.spans(SpanKind.Month).isEmpty())
    }

    // Today's summary was deleted: this week, this month, and now, do it again, and the mark and the first level are as long as it's been left, and we'll clear it all together
    @Test fun deletedMarkersDoNotDragTodayBackAndExpireWithTheirLevel() {
        val p = pool()
        dayWith(p, mon, "What happened today", partial = true)
        p.deleteDay(mon)
        notes(p, mon, "Later", madeAt = mon * dayMs + 23 * 3_600_000L + 5)
        assertFalse(p.todayStale(mon))
        assertTrue(p.dayRemoved(mon))
        assertTrue(p.expire(mon + LearnTuning.DAYS_KEEP + 1))
        assertFalse(p.dayRemoved(mon))
        val q = pool()
        dayWith(q, mon, "Monday")
        week(q, mon, at = nextMon * dayMs)
        q.deleteSpan(SpanKind.Week, mon)
        q.deleteDay(mon)
        assertTrue(q.clear())
        assertTrue(q.removedSpans(SpanKind.Week).isEmpty() && !q.dayRemoved(mon))
    }


    // A summary of the week and month: write down; remove the day (one week) on which it was based, remove a App, remove the sentence together
    @Test fun spanBriefsAreStoredAndClearedWithTheLinesTheyDescribed() {
        fun fresh() = pool().also { p ->
            dayWith(p, mon, "Monday")
            dayWith(p, mon + 1, "Tuesday", pkg = "com.mail")
            val w = p.spanInput(SpanKind.Week, mon, withPartial = false)
            p.setSpan(SpanKind.Week, mon, w, w.indices.map { NoteSignal(listOf(it), "Week:" + w[it].line.text) }, (mon + 7) * dayMs, partial = false, brief = "Two things this week")
            val m = p.spanInput(SpanKind.Month, oct, withPartial = true)
            p.setSpan(SpanKind.Month, oct, m, m.indices.map { NoteSignal(listOf(it), "Month:" + m[it].line.text) }, (mon + 8) * dayMs, partial = true, brief = "Two things this month")
        }
        fresh().let { p ->
            assertEquals("Two things this week", p.span(SpanKind.Week, mon)!!.brief)
            assertEquals("Two things this month", p.span(SpanKind.Month, oct)!!.brief)
            assertEquals("Two things this week", pool(p.data()).span(SpanKind.Week, mon)!!.brief)
        }
        // Delete the day of the day: the week and month are based on its sentence, and the overview is cleared
        fresh().let { p ->
            assertTrue(p.deleteDay(mon))
            assertEquals(listOf("WEEK: Tuesday"), p.span(SpanKind.Week, mon)!!.lines.map { it.text })
            assertEquals("", p.span(SpanKind.Week, mon)!!.brief)
            assertEquals("", p.span(SpanKind.Month, oct)!!.brief)
        }
        // Delete the weekly summary: the monthly summary was based on its sentence, and the summary was cleared
        fresh().let { p ->
            assertTrue(p.deleteSpan(SpanKind.Week, mon))
            assertEquals("", p.span(SpanKind.Month, oct)!!.brief)
        }
        // Clear a App
        fresh().let { p ->
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals("", p.span(SpanKind.Week, mon)!!.brief)
            assertEquals("", p.span(SpanKind.Month, oct)!!.brief)
        }
        // Delete the paragraph summary: the week and month overview of that day is cleared, even if no sentence is removed as a result (when the paragraph summary is due, and it is not remembered in the sentence)
        fresh().let { p ->
            val extra = notes(p, mon + 2, "I didn't get the quote from that day").single()
            assertTrue(p.delete(extra.id))
            assertEquals(2, p.span(SpanKind.Week, mon)!!.lines.size)
            assertEquals("", p.span(SpanKind.Week, mon)!!.brief)
            assertEquals("", p.span(SpanKind.Month, oct)!!.brief)
        }
        // Less than a sentence: no
        fresh().let { p ->
            val w = p.spanInput(SpanKind.Week, mon, withPartial = false)
            p.setSpan(SpanKind.Week, mon, w, listOf(NoteSignal(listOf(0), "Just one sentence"), NoteSignal(listOf(9), "It's not true")), (mon + 9) * dayMs, partial = false, brief = "Two things")
            assertEquals("", p.span(SpanKind.Week, mon)!!.brief)
        }
    }
}
