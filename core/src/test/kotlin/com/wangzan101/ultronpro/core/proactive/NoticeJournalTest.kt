package com.wangzan101.ultronpro.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeJournalTest {
    private var now = 1_000_000_000L
    private fun journal(capacity: Int = 100, keepMs: Long = 48 * 3_600_000L, data: NoticeJournalData? = null) =
        NoticeJournal(data, capacity, keepMs) { now }
    private fun plain(key: String, text: String, at: Long = now, title: String = "T", pkg: String = "com.chat") =
        NoticeRecord(key, pkg, at, title, text)

    // Notation in the inbox is lit and cut off, and the log is still in place and each paragraph of the same notification is in the first paragraph
    @Test fun keepsEveryDistinctTextOfANotificationInOrder() {
        val j = journal()
        assertEquals(1, j.add(plain("k", "[Article 1] A: are you there?", at = now + 1)))
        assertEquals(1, j.add(plain("k", "A:, come tomorrow?", at = now + 2)))
        // Reissued without repetition
        assertEquals(0, j.add(plain("k", "A:, come tomorrow?", at = now + 3)))
        assertEquals(1, j.add(plain("other", "It's coming", at = now + 4, pkg = "com.mail")))
        assertEquals(listOf("[Article 1] A: are you there?", "A:, come tomorrow?", "It's coming"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertEquals(listOf("com.chat", "com.chat", "com.mail"), j.between(0, Long.MAX_VALUE).map { it.packageName })
        // It's empty
        assertEquals(0, j.add(plain("e", "", title = "")))
    }

    // Every re-mail with a session style carries the message from the front: each message is only recorded once, with who said it and its own time
    // Fingerprints are only 32 bits, and two different sentences will hit: one hit the other, both words to be recorded
    @Test fun differentTextsWithTheSameFingerprintAreBothRecorded() {
        // The same thing with the Aa, the same with the hashCode
        assertEquals(listOf("T", null, "Aa").hashCode(), listOf("T", null, "BB").hashCode())
        val j = journal()
        assertEquals(1, j.add(plain("k", "Aa", at = now + 1)))
        assertEquals(1, j.add(plain("k", "BB", at = now + 2)))
        assertEquals(0, j.add(plain("k", "BB", at = now + 3)))
        assertEquals(listOf("Aa", "BB"), j.between(0, Long.MAX_VALUE).map { it.text })
        // Same for session style
        val said = now
        assertEquals(listOf("a", "Aa", said).hashCode(), listOf("a", "BB", said).hashCode())
        val styled = journal()
        fun chat(at: Long, vararg texts: String) = NoticeRecord("c", "com.chat", at, "T", "", conversation = true,
            messages = texts.map { NoticeMessage("a", it, said) })
        assertEquals(1, styled.add(chat(now + 1, "Aa")))
        assertEquals(1, styled.add(chat(now + 2, "Aa", "BB")))
        assertEquals(0, styled.add(chat(now + 3, "Aa", "BB")))
    }

    // Reissued as it is; but the same sentence (the next day's greeting) sent more than half a day is new, remember - otherwise it was not in the summary of that day
    @Test fun theSameTextIsRecordedAgainAfterALongGap() {
        val j = journal()
        val t0 = now
        assertEquals(1, j.add(plain("k", "Good morning", at = t0)))
        assertEquals(0, j.add(plain("k", "Good morning", at = t0 + LearnTuning.REPEAT_WINDOW_MS - 1)))
        now = t0 + LearnTuning.REPEAT_WINDOW_MS
        assertEquals(1, j.add(plain("k", "Good morning", at = now)))
        assertEquals(2, j.between(0, Long.MAX_VALUE).size)
    }

    @Test fun messagingStyleRecordsEachMessageOnce() {
        val j = journal()
        val m1 = NoticeMessage("Alice", "hi", now + 1); val m2 = NoticeMessage("Bob", "hello", now + 2); val m3 = NoticeMessage(null, "ok", 0)
        assertEquals(2, j.add(NoticeRecord("k", "com.chat", now + 2, "Group", "hello", listOf(m1, m2))))
        assertEquals(1, j.add(NoticeRecord("k", "com.chat", now + 9, "Group", "ok", listOf(m1, m2, m3))))
        val all = j.between(0, Long.MAX_VALUE)
        assertEquals(listOf("Alice" to "hi", "Bob" to "hello", null to "ok"), all.map { it.sender to it.text })
        assertTrue(all.all { it.title == "Group" })
        // The message is out of time. Use the notice
        assertEquals(listOf(now + 1, now + 2, now + 9), all.map { it.atMs })
    }

    @Test fun readsATimeRangeOldestFirst() {
        val j = journal()
        j.add(plain("b", "second", at = now + 200))
        j.add(plain("a", "first", at = now + 100))
        j.add(plain("c", "third", at = now + 300))
        assertEquals(listOf("first", "second"), j.between(now + 100, now + 300).map { it.text })
        assertEquals(emptyList<String>(), j.between(now + 301, now + 400).map { it.text })
    }

    @Test fun boundedByAgeAndCount() {
        val j = journal(capacity = 3, keepMs = 1_000)
        j.add(plain("old", "too old", at = now - 5_000))
        assertEquals(0, j.size)
        (1..5).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(listOf("t3", "t4", "t5"), j.between(0, Long.MAX_VALUE).map { it.text })
        now += 2_000
        j.add(plain("new", "fresh", at = now))
        assertEquals(listOf("fresh"), j.between(0, Long.MAX_VALUE).map { it.text })
    }

    // Remove the ticking or disabled App: records; disable the function: clear and record when it started again
    @Test fun purgeByAppAndClear() {
        val j = journal()
        val started = j.sinceMs
        j.add(plain("a", "x", pkg = "com.chat"))
        j.add(plain("b", "y", pkg = "com.mail"))
        j.removePackages { it != "com.chat" }
        assertEquals(listOf("y"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertEquals(started, j.sinceMs)
        now += 60_000
        j.clear()
        assertEquals(0, j.size)
        assertEquals(now, j.sinceMs)
        // And then we'll take the same thing back to the record
        assertEquals(1, j.add(plain("b", "y", pkg = "com.mail")))
    }

    // Save and read back (restart): content, starting with the last one
    @Test fun dataRoundTripKeepsEntriesAndSince() {
        val j = journal()
        val since = j.sinceMs
        j.add(plain("a", "one", at = now + 1))
        j.add(NoticeRecord("s", "com.chat", now + 2, "Group", "x", listOf(NoticeMessage("Alice", "hi", now + 2))))
        now += 3_600_000
        val back = journal(data = j.data())
        assertEquals(since, back.sinceMs)
        assertEquals(j.between(0, Long.MAX_VALUE), back.between(0, Long.MAX_VALUE))
        assertEquals(listOf("one", "hi"), back.between(0, Long.MAX_VALUE).map { it.text })
        // Only Hash
        assertTrue(back.data().entries.none { it.keyId == "a" || it.keyId == "s" })
        assertEquals(NoticeDedup.idOf("a"), back.data().entries.first().keyId)
    }

    // The same notification after restart is re-issued as it is, or re-transmitted with the previous messages: only the new paragraph
    @Test fun repostsAfterRestartAreNotRecordedAgain() {
        val j = journal()
        val m1 = NoticeMessage("Alice", "hi", now + 1); val m2 = NoticeMessage("Bob", "hello", now + 2)
        j.add(NoticeRecord("s", "com.chat", now + 2, "Group", "hello", listOf(m1, m2)))
        j.add(plain("p", "A:, come tomorrow?", at = now + 3))
        val back = journal(data = j.data())
        assertEquals(0, back.add(plain("p", "A:, come tomorrow?", at = now + 9)))
        val m3 = NoticeMessage("Alice", "new one", now + 10)
        assertEquals(1, back.add(NoticeRecord("s", "com.chat", now + 10, "Group", "new one", listOf(m1, m2, m3))))
        assertEquals(listOf("hi", "hello", "A:, come tomorrow?", "new one"), back.between(0, Long.MAX_VALUE).map { it.text })
    }

    // The last word is deleted: the same without a new notice, and the same when read back
    @Test fun expiresWithoutNewNotifications() {
        val j = journal(keepMs = 1_000)
        j.add(plain("a", "old", at = now))
        now += 500
        j.add(plain("b", "newer", at = now))
        assertFalse(j.expire())
        now += 600
        assertTrue(j.expire())
        assertEquals(listOf("newer"), j.between(0, Long.MAX_VALUE).map { it.text })
        val saved = j.data()
        now += 1_000
        assertEquals(0, journal(keepMs = 1_000, data = saved).size)
    }

    // The day that was finished: the whole paragraph is gone
    @Test fun removeBeforeDropsADigestedDay() {
        val j = journal()
        j.add(plain("a", "yesterday", at = now + 1))
        j.add(plain("b", "today", at = now + 100))
        assertTrue(j.removeBefore(now + 50))
        assertEquals(listOf("today"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertFalse(j.removeBefore(now + 50))
    }

    // Subsections are used: which App is due, which it has not yet been summed up, and which has not been made (if not done) and has not appeared again, and also after it has been saved
    @Test fun pendingDueAndNoted() {
        val j = journal()
        (1..3).forEach { j.add(plain("a$it", "a$it", at = now + it, pkg = "com.a")) }
        j.add(plain("b1", "b1", at = now + 10, pkg = "com.b"))
        assertNull(j.due(now + 20, { true }, dueCount = 5, dueAgeMs = 1_000))
        assertEquals("com.a", j.due(now + 20, { true }, dueCount = 3, dueAgeMs = 1_000))
        // Counting by time; making the oldest by the end of the term; not summarizing App without looking
        assertEquals("com.a", j.due(now + 2_000, { true }, dueCount = 50, dueAgeMs = 1_000))
        assertEquals("com.b", j.due(now + 2_000, { it != "com.a" }, dueCount = 50, dueAgeMs = 1_000))
        val batch = j.pending("com.a", limit = 2)
        assertEquals(listOf("a1", "a2"), batch.map { it.text })
        assertTrue(j.markNoted(batch))
        assertFalse(j.markNoted(batch))
        assertEquals(listOf("a3"), j.pending("com.a", 10).map { it.text })
        assertEquals(2, j.pendingCount)
        val back = journal(data = j.data())
        assertEquals(listOf("a3"), back.pending("com.a", 10).map { it.text })
        // It's still in the picture
        assertEquals(4, back.size)
    }

    // The message itself is filled in by App for notification: fill in to the future time of dispatch (or not to pass, and to a future date)
    @Test fun aMessageTimeInTheFutureIsClampedToThePostTime() {
        val j = journal(keepMs = 1_000)
        val future = NoticeMessage("Eve", "from the future", now + 10_000_000)
        val ok = NoticeMessage("Bob", "fine", now - 10)
        j.add(NoticeRecord("s", "com.chat", now, "Group", "x", listOf(ok, future)))
        assertEquals(listOf(now - 10, now), j.between(0, Long.MAX_VALUE).map { it.atMs })
        now += 2_000
        assertTrue(j.expire())
        assertEquals(0, j.size)
    }

    // The numbers were packed and the old ones were squeezed out, "When is it all?" They were moved back, and they were stored and read back, and they were emptied and recalculated
    @Test fun completeSinceMovesWhenTheCapEvicts() {
        val j = journal(capacity = 3)
        val started = j.sinceMs
        (1..3).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(started, j.completeSinceMs)
        (4..5).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(now + 2, j.completeSinceMs)
        assertEquals(started, j.sinceMs)
        val back = journal(capacity = 3, data = j.data())
        assertEquals(now + 2, back.completeSinceMs)
        // The last one that was removed after the reservation period was not "squeezed."
        val k = journal(capacity = 100, keepMs = 1_000)
        k.add(plain("a", "x", at = now))
        now += 5_000
        k.add(plain("b", "y", at = now))
        assertEquals(k.sinceMs, k.completeSinceMs)
        now += 10
        back.clear()
        assertEquals(now, back.completeSinceMs)
    }

    // Which notifications are written according to the sentence segment summary: search by App, session name, start and end time (both included); the session name is calculated in the same way as when saving sentences (removing the number of unread items)
    @Test fun aroundFindsOneChatsEntriesInsideTheWindow() {
        val j = NoticeJournal(clock = { 10_000L })
        fun rec(key: String, pkg: String, at: Long, title: String, text: String) = NoticeRecord(key, pkg, at, title, text)
        j.add(rec("a", "com.chat", 1_000, "Parents (2 new messages)", "Tomorrow's meeting"))
        j.add(rec("a", "com.chat", 2_000, "Parents (3 new messages)", "Copy that"))
        j.add(rec("b", "com.chat", 2_500, "Group of colleagues", "Zhang San-Li's weekly newspaper"))
        j.add(rec("c", "com.mail", 2_000, "Parents", "Something else, App"))
        j.add(rec("a", "com.chat", 9_000, "Parents (4 new messages)", "I'll change it to the day after tomorrow"))
        assertEquals(listOf("Tomorrow's meeting", "Copy that"), j.around("com.chat", "Parents", 1_000, 2_000).map { it.text.substringAfter("]") })
        // The sentence that doesn't remember the session name (the paragraphs on which it is based are not the same session): this App is given all this time
        assertEquals(3, j.around("com.chat", null, 1_000, 2_500).size)
        assertTrue(j.around("com.chat", "Parents", 3_000, 8_000).isEmpty())
        assertTrue(j.around("com.other", null, 0, 10_000).isEmpty())
    }
}
