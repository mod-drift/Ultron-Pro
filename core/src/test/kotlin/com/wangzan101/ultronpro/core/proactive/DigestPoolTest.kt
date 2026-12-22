package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigestPoolTest {
    private val utc = ZoneOffset.UTC
    private val day = LearnTuning.DAY_MS
    private val t0 = 20_000 * day + 9 * 3_600_000L
    private var n = 0
    private fun pool(data: DigestData = DigestData()) = DigestPool(data) { "d${++n}" }
    private fun entry(at: Long, title: String = "Parents", pkg: String = "com.chat") = NoticeEntry(pkg, at, title, "Mr. Wang", "x", keyId = "k", sig = at.toInt())

    @Test fun notesCarryTheirGroundsNotTheText() {
        val p = pool()
        val entries = listOf(entry(t0), entry(t0 + 60_000), entry(t0 + 120_000, title = "The other group"))
        assertEquals(2, p.add("com.chat", entries, listOf(NoteSignal(listOf(0, 1), "Mr. Wang has announced a meeting tomorrow"), NoteSignal(listOf(1, 2, 9), "Both groups are talking about spring swim")), utc))
        val (a, b) = p.notes(20_000)
        assertEquals(DigestNote("d1", "com.chat", 20_000, t0, t0 + 60_000, 2, "Parents", "Mr. Wang has announced a meeting tomorrow"), a)
        // The paragraphs based on are not the same session: do not write the session name
        assertNull(b.title)
        assertEquals(3 - 1, b.count)
        // Ungrounded, unwritten, unwritten
        assertEquals(0, p.add("com.chat", entries, listOf(NoteSignal(listOf(7), "x"), NoteSignal(listOf(0), " ")), utc))
    }

    // The latest paragraph in the day-based notice; session names are checked with the same contact display (number, web site not properly listed)
    @Test fun dayAndTitle() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0 + day - 9 * 3_600_000L - 1), entry(t0 + day)), listOf(NoteSignal(listOf(0, 1), "It's midnight")), utc)
        assertEquals(20_001L, p.all().single().day)
        p.add("com.sms", listOf(entry(t0, title = "13812345678", pkg = "com.sms")), listOf(NoteSignal(listOf(0), "Someone texted me")), utc)
        assertEquals("13812345678", p.all().last().title)
    }

    @Test fun purgeExpireAndRoundTrip() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "a")), utc)
        p.add("com.mail", listOf(entry(t0 + day, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "b")), utc)
        assertEquals(p.all(), pool(p.data()).all())
        assertFalse(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS))
        assertTrue(p.expire(20_001 + LearnTuning.NOTES_KEEP_DAYS))
        assertEquals(listOf("b"), p.all().map { it.text })
        assertTrue(p.removePackages { it != "com.mail" })
        assertTrue(p.all().isEmpty())
        assertFalse(p.clear())
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "c")), utc)
        assertTrue(p.delete(p.all().single().id))
    }

    private fun seeded(): DigestPool = pool().also { p ->
        p.add("com.chat", listOf(entry(t0)), listOf(NoteSignal(listOf(0), "About the chat")), utc)
        p.add("com.mail", listOf(entry(t0 + 60_000, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "The mail")), utc)
        p.add("com.chat", listOf(entry(t0 + day)), listOf(NoteSignal(listOf(0), "The next day")), utc)
    }

    // What day to do: the earliest day before today, with sentences, not yet fully summarized, and the day when the notice was numbered
    @Test fun dueDayIsTheEarliestSettledPastDayWithoutAFullDigest() {
        val p = seeded()
        assertNull(p.dueDay(20_000) { true })
        assertEquals(20_000L, p.dueDay(20_001) { true })
        assertNull(p.dueDay(20_001) { false })
        assertEquals(20_000L, p.dueDay(20_005) { true })
        // The "to date" part is not finished; it's the next day after the full job; nothing is ever done
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "x")), t0, partial = true)
        assertEquals(20_000L, p.dueDay(20_005) { true })
        p.setDay(20_000, p.dayInput(20_000), emptyList(), t0, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        assertEquals(emptyList<DigestLine>(), p.day(20_000)!!.lines)
        // The announcement was not made, but wait, not the next day
        assertNull(p.dueDay(20_005) { it != 20_001L })
    }

    // Every sentence summarized that day remembers the sentence on which it is based and which App they are from; it doesn't mean the lack of foundation
    @Test fun dayLinesKeepTheirGrounds() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Two things"), NoteSignal(listOf(7), "It's not true"), NoteSignal(listOf(1), " ")), t0 + 5, partial = false)
        val d = p.day(20_000)!!
        assertEquals(listOf(DigestLine("Two things", input.map { it.id }, listOf("com.chat", "com.mail"))), d.lines)
        assertEquals(2, d.noteCount)
        assertEquals(t0 + 5, d.madeAtMs)
        assertEquals(listOf(20_000L), p.days().map { it.day })
        assertEquals(p.data(), pool(p.data()).data())
    }

    // The sentence of the App: that is no longer summarized, and the words that were based on it were removed that day
    @Test fun purgingAnAppRemovesTheDayLinesThatDrewOnIt() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Two Apps"), NoteSignal(listOf(1), "Only mail")), t0, partial = false)
        assertTrue(p.removePackages { it != "com.chat" })
        assertEquals(listOf("Only mail"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(listOf("The mail"), p.all().map { it.text })
        assertFalse(p.removePackages { it != "com.chat" })
    }

    @Test fun daysExpireAndCanBeDeleted() {
        val p = seeded()
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "x")), t0, partial = false)
        assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 1))
        assertEquals(1, p.days().size)
        assertTrue(p.expire(20_000 + LearnTuning.DAYS_KEEP + 1))
        assertTrue(p.days().isEmpty())
        p.setDay(20_010, emptyList(), emptyList(), t0, partial = false)
        assertTrue(p.deleteDay(20_010))
        assertFalse(p.deleteDay(20_010))
        p.setDay(20_011, emptyList(), emptyList(), t0, partial = false)
        assertTrue(p.clear())
        assertTrue(p.days().isEmpty())
    }

    // The lock was unlocked after yesterday's summary, and the last night's notice was filled in and written in as a sentence: a new one was to be made that day, and only once
    @Test fun aDayIsRedoneWhenNotesAreWrittenAfterItsDigest() {
        val p = seeded()
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "It's done this morning")), 1_000, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        p.add("com.chat", listOf(entry(t0 + 3_600_000)), listOf(NoteSignal(listOf(0), "I received it later")), utc, nowMs = 2_000)
        assertEquals(20_000L, p.dueDay(20_005) { true })
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(2), "Redo")), 3_000, partial = false)
        assertEquals(20_001L, p.dueDay(20_005) { true })
        // You can't redo the sentence more than once when you can put it in the requested amount
        val busy = pool()
        repeat(LearnTuning.DAY_NOTES_MAX + 5) { i -> busy.add("com.chat", listOf(entry(t0 + i)), listOf(NoteSignal(listOf(0), "n$i")), utc, nowMs = 10) }
        busy.setDay(20_000, busy.dayInput(20_000), emptyList(), 20, partial = false)
        assertNull(busy.dueDay(20_005) { true })
    }

    // Level 4 retention is the same algorithm: N days from the last day of the tube, N+1 days away
    @Test fun everyLevelIsKeptTheSameWayCountedFromItsLastDay() {
        val today = 20_000L
        fun line() = listOf(DigestLine("x", apps = listOf("com.chat")))
        val week = DigestPool.weekOf(today - 300)
        val month = DigestPool.monthOf(today - 800)
        val monthEnd = java.time.LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay() - 1
        val data = DigestData(
            notes = listOf(DigestNote("n", "com.chat", today, 1L, 1L, 1, text = "x", madeAtMs = 1L)),
            days = listOf(DayDigest(today, 1L, line())),
            weeks = listOf(SpanDigest(week, 1L, line())),
            months = listOf(SpanDigest(month, 1L, line())),
        )
        // Each level: the last day after the day, the day is still here, the day is gone
        fun alive(at: Long) = pool(data).also { it.expire(at) }
        assertEquals(1, alive(today + LearnTuning.NOTES_KEEP_DAYS).all().size)
        assertEquals(0, alive(today + LearnTuning.NOTES_KEEP_DAYS + 1).all().size)
        assertEquals(1, alive(today + LearnTuning.DAYS_KEEP).days().size)
        assertEquals(0, alive(today + LearnTuning.DAYS_KEEP + 1).days().size)
        assertEquals(1, alive(week + 6 + LearnTuning.WEEKS_KEEP_DAYS).spans(SpanKind.Week).size)
        assertEquals(0, alive(week + 6 + LearnTuning.WEEKS_KEEP_DAYS + 1).spans(SpanKind.Week).size)
        // The month count is from the last day of the month
        assertEquals(1, alive(monthEnd + LearnTuning.MONTHS_KEEP_DAYS).spans(SpanKind.Month).size)
        assertEquals(0, alive(monthEnd + LearnTuning.MONTHS_KEEP_DAYS + 1).spans(SpanKind.Month).size)
        assertEquals(1, alive(month + LearnTuning.MONTHS_KEEP_DAYS + 1).spans(SpanKind.Month).size)
    }

    // If there are more than one sentence per day, please allow it to be put in: Each App takes turns to take it, and each App keeps new ones (Apps that talk a lot will not squeeze out the others), and the ones that are not put in are counted;
    // Counting doesn't mean you have to do it again
    @Test fun aDayWithTooManyNotesKeepsEveryAppAndCountsWhatWasLeftOut() {
        val p = pool()
        val max = LearnTuning.DAY_NOTES_MAX
        // Morning: One sentence each for other apps; after that, the chat app wrote more sentences than the upper limit in one breath
        p.add("com.mail", listOf(entry(t0, pkg = "com.mail")), listOf(NoteSignal(listOf(0), "Morning mail")), utc, nowMs = 10)
        p.add("com.bank", listOf(entry(t0 + 1, pkg = "com.bank")), listOf(NoteSignal(listOf(0), "Morning check")), utc, nowMs = 10)
        repeat(max + 10) { i -> p.add("com.chat", listOf(entry(t0 + 100 + i)), listOf(NoteSignal(listOf(0), "Chat $i")), utc, nowMs = 10) }
        val input = p.dayInput(20_000)
        assertEquals(max, input.size)
        assertTrue(input.any { it.text == "Morning mail" } && input.any { it.text == "Morning check" })
        // Chat App left new ones; whole copies from old to new over time
        assertTrue(input.any { it.text == "Chat ${max + 9}" })
        assertFalse(input.any { it.text == "Chat 0" })
        assertEquals(input.sortedBy { it.fromMs }, input)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "This day")), 20, partial = false)
        assertEquals(12, p.day(20_000)!!.leftOut)
        assertEquals(max, p.day(20_000)!!.noteCount)
        assertNull(p.dueDay(20_005) { true })
        // ♪ Can put down a day ♪ ♪ Nothing left ♪
        val small = seeded()
        small.setDay(20_000, small.dayInput(20_000), emptyList(), 20, partial = false)
        assertEquals(0, small.day(20_000)!!.leftOut)
    }

    // The same number of weekly (monthly) summarized inputs recorded when they are not released
    @Test fun aSpanRecordsHowManyLowerLinesDidNotFit() {
        val long = "Long".repeat(LearnTuning.SPAN_INPUT_CHARS / 2 - 10)
        val week = DigestPool.weekOf(20_000)
        val p = pool(DigestData(days = (0..2).map { d -> DayDigest(week + d, 1L, listOf(DigestLine("$d$long", apps = listOf("com.chat")))) }))
        val input = p.spanInput(SpanKind.Week, week, withPartial = false)
        assertEquals(2, input.size)
        p.setSpan(SpanKind.Week, week, input, listOf(NoteSignal(listOf(0), "This week")), 5, partial = false)
        assertEquals(1, p.spans(SpanKind.Week).single().leftOut)
        // The sentence was all set for this week, but the day of the day that he was put together, he missed the 7 sentence: the week was not all; the month was then taken up
        val month = DigestPool.monthOfWeek(week)
        val q = pool(DigestData(days = listOf(
            DayDigest(week, 1L, listOf(DigestLine("Monday", apps = listOf("com.chat"))), leftOut = 7),
            DayDigest(week + 1, 1L, listOf(DigestLine("Tuesday", apps = listOf("com.chat")))),
        )))
        q.setSpan(SpanKind.Week, week, q.spanInput(SpanKind.Week, week, withPartial = false), listOf(NoteSignal(listOf(0, 1), "This week")), 5, partial = false)
        assertEquals(7, q.spans(SpanKind.Week).single().leftOut)
        q.setSpan(SpanKind.Month, month, q.spanInput(SpanKind.Month, month, withPartial = false), listOf(NoteSignal(listOf(0), "This month")), 6, partial = false)
        assertEquals(7, q.spans(SpanKind.Month).single().leftOut)
    }

    // Only in the weekly and monthly summaries are the sentences of App (the words of that day are out): when they are removed, they are removed, and the other Apps are kept
    @Test fun purgingAnAppAlsoDropsWeekAndMonthLinesThatCiteOnlyThem() {
        val p = pool(DigestData(
            weeks = listOf(SpanDigest(19_999, 1L, listOf(DigestLine("A week of chats", apps = listOf("com.chat")), DigestLine("The week of the mail", apps = listOf("com.mail"))))),
            months = listOf(SpanDigest(19_980, 1L, listOf(DigestLine("The two together", apps = listOf("com.chat", "com.mail"))))),
        ))
        assertTrue(p.removePackages { it != "com.chat" })
        assertEquals(listOf("The week of the mail"), p.spans(SpanKind.Week).single().lines.map { it.text })
        assertTrue(p.spans(SpanKind.Month).single().lines.isEmpty())
        assertFalse(p.removePackages { it != "com.chat" })
    }

    // The request was cleared of a App: the whole sentence that merged it was not just crossed from the basis
    @Test fun aLineThatDrewOnAPurgedNoteIsDroppedWhole() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.removePackages { it != "com.mail" }
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "Chat and e-mail"), NoteSignal(listOf(0), "Just talking")), t0, partial = false)
        assertEquals(listOf("Just talking"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(listOf("com.chat"), p.day(20_000)!!.lines.single().apps)
    }

    // User deletes a sentence summing up: the sentence on which it was based was removed (even if it was based on another sentence); the other sentence is kept and not reworked on that day
    @Test fun deletingANoteRemovesTheDayLinesBuiltOnIt() {
        val p = pool()
        p.add("com.chat", listOf(entry(t0), entry(t0 + 1), entry(t0 + 2)),
            listOf(NoteSignal(listOf(0), "First sentence"), NoteSignal(listOf(1), "Second sentence"), NoteSignal(listOf(2), "Third sentence")), utc, nowMs = t0 + 10)
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0, 1), "It's a pair"), NoteSignal(listOf(2), "Only three")), t0 + 20, partial = false)
        assertTrue(p.delete(input[0].id))
        assertEquals(listOf("Only three"), p.day(20_000)!!.lines.map { it.text })
        assertEquals(2, p.notes(20_000).size)
        assertNull(p.dueDay(20_001) { true })
        // Without that sentence, nothing moves
        assertFalse(p.delete("nope"))
    }


    // ---- A summary summary ----

    // Write, read back; this field is empty in the old disk
    @Test fun theBriefIsStoredWithTheDigestAndSurvivesARoundTrip() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "Chat"), NoteSignal(listOf(1), "Mail")), t0, partial = false, brief = "Talk and email")
        assertEquals("Talk and email", p.day(20_000)!!.brief)
        assertEquals("Talk and email", pool(p.data()).day(20_000)!!.brief)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(DigestData.serializer(), """{"days":[{"day":20000,"madeAtMs":1,"lines":[{"text":"x"}]}]}""")
        assertEquals("", pool(old).day(20_000)!!.brief)
        // Undelivered, not when redoing: empty
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "Chat")), t0 + 1, partial = false)
        assertEquals("", p.day(20_000)!!.brief)
    }

    // Fewer sentences than given (no basis, no basis) or none: no summary
    @Test fun theBriefIsNotKeptWhenALineWasNotStored() {
        val p = seeded()
        val input = p.dayInput(20_000)
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "Chat"), NoteSignal(listOf(7), "It's not true")), t0, partial = false, brief = "Two things")
        assertEquals("", p.day(20_000)!!.brief)
        p.setDay(20_000, input, emptyList(), t0, partial = false, brief = "Nothing")
        assertEquals("", p.day(20_000)!!.brief)
        // The App was cleared while requesting it: not according to the whole sentence, not in the general
        p.removePackages { it != "com.mail" }
        p.setDay(20_000, input, listOf(NoteSignal(listOf(0), "Chat"), NoteSignal(listOf(1), "Mail")), t0, partial = false, brief = "Chat and email")
        assertEquals(listOf("Chat"), p.day(20_000)!!.lines.map { it.text })
        assertEquals("", p.day(20_000)!!.brief)
    }

    // There are sentences removed: the summary is cleared (the deleted matter cannot be left in the summary); the unmoved one is not clear
    @Test fun removingALineClearsThatDigestsBrief() {
        fun fresh() = seeded().also { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Chat"), NoteSignal(listOf(1), "Mail")), t0, partial = false, brief = "First day")
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "The next day")), t0 + day, partial = false, brief = "Day two")
        }
        // Delete sub-paragraphs
        fresh().let { p ->
            assertTrue(p.delete(p.notes(20_000).first().id))
            assertEquals(listOf("Mail"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("Day two", p.day(20_001)!!.brief)
        }
        // Clear a App
        fresh().let { p ->
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("Day two", p.day(20_001)!!.brief)
        }
        // The sentence that was deleted was not based on any of the sentences that were left behind (the model is written, the one that was not): the overview is clear
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only a chat")), t0, partial = false, brief = "Chat and email")
            val mail = p.notes(20_000).single { it.packageName == "com.mail" }
            assertTrue(p.delete(mail.id))
            assertEquals(listOf("Only a chat"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
        }
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only a chat")), t0, partial = false, brief = "Chat and email")
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(1, p.day(20_000)!!.lines.size)
            assertEquals("", p.day(20_000)!!.brief)
        }
        // The request was accompanied by a deletion, and the sentence left in the reply was not missing (all but the one that remained), but the summary was written in its entirety: no
        seeded().let { p ->
            val sent = p.dayInput(20_000)
            assertTrue(p.delete(sent.single { it.packageName == "com.mail" }.id))
            val chat = sent.indexOfFirst { it.packageName == "com.chat" }
            p.setDay(20_000, sent, listOf(NoteSignal(listOf(chat), "Only a chat")), t0, partial = false, brief = "Chat and email")
            assertEquals(listOf("Only a chat"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
        }
        // The request for weekly summary omitted the day of one of the days: likewise, not a summary (and the month in which the summary was made)
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "The first day")), t0, partial = false)
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "The next day")), t0 + LearnTuning.DAY_MS, partial = false)
            val week = DigestPool.weekOf(20_000)
            val sent = p.spanInput(SpanKind.Week, week, true)
            assertEquals(2, sent.size)
            assertTrue(p.deleteDay(20_000))
            val kept = sent.indexOfFirst { it.line.text == "The next day" }
            p.setSpan(SpanKind.Week, week, sent, listOf(NoteSignal(listOf(kept), "Only the next day")), t0 + 2 * LearnTuning.DAY_MS, partial = true, brief = "Two days")
            assertEquals(listOf("Only the next day"), p.span(SpanKind.Week, week)!!.lines.map { it.text })
            assertEquals("", p.span(SpanKind.Week, week)!!.brief)
        }
        // What App was found in the days that App: was due to expire and the sentence that was left behind (the many quotes of the model).
        // Summarizes which App sentences you remember, and clears them; the other Apps are unaffected
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Only a chat")), t0, partial = false, brief = "Chat and email")
            p.setDay(20_001, p.dayInput(20_001), listOf(NoteSignal(listOf(0), "The next day")), t0 + day, partial = false, brief = "Day two")
            assertEquals(listOf("com.chat", "com.mail"), p.day(20_000)!!.briefApps)
            assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 2))
            assertTrue(p.all().isEmpty())
            assertFalse("It's none of this. App: doesn't move", p.removePackages { it != "com.other" })
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(listOf("Only a chat"), p.day(20_000)!!.lines.map { it.text })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals("Day two", p.day(20_001)!!.brief)
        }
        // The summary of week is also a reflection of the source
        seeded().let { p ->
            p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Chat"), NoteSignal(listOf(1), "Mail")), t0, partial = false)
            val week = DigestPool.weekOf(20_000)
            val sent = p.spanInput(SpanKind.Week, week, true)
            val chat = sent.indexOfFirst { it.line.apps == listOf("com.chat") }
            p.setSpan(SpanKind.Week, week, sent, listOf(NoteSignal(listOf(chat), "Only a chat")), t0 + day, partial = true, brief = "Chat and email")
            // No weekly summary sentence still in place leads to the mail; the sentence in the summary will be removed from the summary on that day and the summary by source will be summarized on the week
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals(listOf("Only a chat"), p.span(SpanKind.Week, week)!!.lines.map { it.text })
            assertEquals("", p.span(SpanKind.Week, week)!!.brief)
        }
        // Unrecorded summary (plus previous item): Clear any App
        pool(DigestData(days = listOf(DayDigest(20_000, t0, listOf(DigestLine("Chat", apps = listOf("com.chat"))), brief = "Previous Summary")))).let { p ->
            assertTrue(p.removePackages { it != "com.mail" })
            assertEquals("", p.day(20_000)!!.brief)
            assertEquals(1, p.day(20_000)!!.lines.size)
        }
        // The paragraph is only based on the cut-off of the sentence, which is still:
        fresh().let { p ->
            assertTrue(p.expire(20_000 + LearnTuning.NOTES_KEEP_DAYS + 1))
            assertEquals(2, p.day(20_000)!!.lines.size)
            assertEquals("First day", p.day(20_000)!!.brief)
        }
    }

    // – The auto-doing of "to now" today -

    /** Write down [n] sentences to summarize today (20_000), all written by [madeAt]. */
    private fun today(p: DigestPool, n: Int, madeAt: Long) {
        val entries = (0 until n).map { entry(t0 + it) }
        p.add("com.chat", entries, entries.indices.map { NoteSignal(listOf(it), "${p.all().size + it + 1} sentence") }, utc, nowMs = madeAt)
    }

    // You've had enough of the sentence, or two or more, and you've waited long enough to do it automatically; you've done nothing
    @Test fun todaysDigestIsDueOnceEnoughNotesHaveGatheredOrWaited() {
        val hour = 3_600_000L
        val p = pool()
        assertFalse(p.todayAutoDue(20_000, t0))
        today(p, 1, t0)
        assertFalse("Just one sentence", p.todayAutoDue(20_000, t0 + 10 * hour))
        today(p, 1, t0 + hour)
        assertFalse("Two sentences, the first one's been waiting for over an hour", p.todayAutoDue(20_000, t0 + LearnTuning.TODAY_AUTO_WAIT_MS - 1))
        assertTrue("Two sentences, the earliest is enough", p.todayAutoDue(20_000, t0 + LearnTuning.TODAY_AUTO_WAIT_MS))
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES - 2, t0 + hour)
        assertTrue("You don't have to wait until you've had enough", p.todayAutoDue(20_000, t0 + hour))
        // Other days are not today's sentences
        assertFalse(p.todayAutoDue(20_001, t0 + 10 * hour))
    }

    // After doing one: there must be new sentences, and it has been long enough since the last one
    @Test fun afterOneDigestTheNextWaitsForNewNotesAndTheInterval() {
        val hour = 3_600_000L
        val p = pool()
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES, t0)
        p.setDay(20_000, p.dayInput(20_000), listOf(NoteSignal(listOf(0), "Until now")), t0 + hour, partial = true)
        assertFalse("No new sentence", p.todayAutoDue(20_000, t0 + 20 * hour))
        today(p, LearnTuning.TODAY_AUTO_READY_NOTES, t0 + 2 * hour)
        assertFalse("There's a new sentence, but it's not long enough to get to the last one", p.todayAutoDue(20_000, t0 + hour + LearnTuning.TODAY_AUTO_INTERVAL_MS - 1))
        assertTrue(p.todayAutoDue(20_000, t0 + hour + LearnTuning.TODAY_AUTO_INTERVAL_MS))
        // User deleted today's: don't do it automatically
        assertTrue(p.deleteDay(20_000))
        assertFalse(p.todayAutoDue(20_000, t0 + 20 * hour))
    }
}
