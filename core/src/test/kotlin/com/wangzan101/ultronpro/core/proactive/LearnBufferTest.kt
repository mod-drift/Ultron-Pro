package com.wangzan101.ultronpro.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnBufferTest {
    private fun rec(key: String, pkg: String = "com.shop", at: Long = 0, title: String = "t $key", text: String = "x $key") =
        NoticeRecord(key, pkg, at, title, text)

    @Test fun oneEventPerDistinctTextOfAKey() {
        val b = LearnBuffer()
        assertTrue(b.capture(rec("a")))
        assertFalse(b.capture(rec("a", at = 5)))
        assertTrue(b.capture(rec("a", text = "changed")))
        assertFalse(b.capture(rec("b", title = " ", text = "")))
        assertEquals(LearnBuffer.Summary(2, 2), b.state.value)
    }

    // Conversational style notifications: The summary uses a few messages in the message list that I just saw this time (with who said it), not the text of the notification - the text is often empty or only the last sentence
    @Test fun newMessagesOfAConversationAreWhatGetsLearnedFrom() {
        val dedup = NoticeDedup()
        val b = LearnBuffer()
        fun post(at: Long, text: String, vararg messages: Pair<String, Long>) {
            val r = NoticeRecord("chat", "com.chat", at, "Alice", text, conversation = true,
                messages = messages.map { (said, time) -> NoticeMessage("Alice", said, time) })
            dedup.admit(r)?.let { b.capture(r, it.newMessages) }
        }
        // The text is empty. Words are on the message list
        post(100, "", "Tomorrow at 3:00" to 90)
        // Two words were said during the lock. Only the last sentence of the notice is in the body
        post(200, "Okay", "Tomorrow at 3:00" to 90, "Take the contract" to 150, "Okay" to 190)
        val batch = b.begin("com.chat")
        assertEquals(listOf("Alice:. Meeting tomorrow at 3:00", "- Alice:, bring the contract. - /, Alice:. - Okay"), batch.map { it.text })
        // These words are in the input that's sent to the model
        val input = NoticeLearn.buildInput("com.chat", batch, emptyList(), "English")
        for (said in listOf("Tomorrow at 3:00", "Take the contract", "Okay")) assertTrue(said, said in input)
    }

    // There's too much new news: at most, the latest ones, and the general has the upper limit, and it's too late to leave it with new ones
    @Test fun manyNewMessagesAreCappedKeepingTheNewest() {
        val b = LearnBuffer()
        val many = (1..9).map { NoticeMessage("A", "m$it", it.toLong()) }
        assertTrue(b.capture(NoticeRecord("chat", "com.chat", 100, "Alice", "", conversation = true, messages = many), many))
        val text = b.begin("com.chat").single().text
        assertEquals((9 - LearnTuning.NEW_LINES_MAX + 1..9).joinToString(" / ") { "A: m$it" }, text)
        val long = (1..3).map { NoticeMessage("A", "$it" + "x".repeat(120), it.toLong()) }
        val c = LearnBuffer()
        c.capture(NoticeRecord("chat", "com.chat", 100, "Alice", "", conversation = true, messages = long), long)
        val kept = c.begin("com.chat").single().text
        assertTrue(kept.length <= LearnTuning.TEXT_MAX)
        assertTrue(kept.startsWith("A: 3"))
        // No new message (not a session style notice): use the usual text
        val d = LearnBuffer()
        d.capture(NoticeRecord("k", "com.shop", 1, "Call in", "Copy that. 20 Dollar"))
        assertEquals("Copy that. 20 Dollar", d.begin("com.shop").single().text)
    }

    // The same App: text that is re-issued in each of the same circulars is not recorded for the next day, and the re-issues that have crossed point for a few minutes are not counted as the following day;
    // But the same sentence that really came out the next day was new -- as was the sum total
    @Test fun theSameTextCountsAgainOnlyAfterALongGap() {
        val day = 24 * 3_600_000L
        val b = LearnBuffer()
        assertTrue(b.capture(rec("greet", at = day - 10 * 60_000, text = "Good morning")))
        // Just past zero, and it's re-issued
        assertFalse(b.capture(rec("greet", at = day + 5 * 60_000, text = "Good morning")))
        b.begin("com.shop")
        b.finish(emptyMap())
        assertFalse(b.capture(rec("greet", at = day + 30 * 60_000, text = "Good morning")))
        // The same sentence the next day
        assertTrue(b.capture(rec("greet", at = 2 * day - 10 * 60_000, text = "Good morning")))
        assertEquals(1, b.pendingCount)
        // It's not exactly half a day. It's a count
        val c = LearnBuffer()
        assertTrue(c.capture(rec("k", at = 0)))
        assertFalse(c.capture(rec("k", at = LearnTuning.REPEAT_WINDOW_MS - 1)))
        assertFalse(c.capture(rec("k", at = LearnTuning.REPEAT_WINDOW_MS)))
        assertFalse(c.capture(rec("k", at = 2 * LearnTuning.REPEAT_WINDOW_MS - 1)))
        assertTrue(c.capture(rec("k", at = 3 * LearnTuning.REPEAT_WINDOW_MS - 1)))
    }

    // An unattended notification is resent by the App every hour as it is for two days: it only counts once (you cannot save several days based on one old message);
    // The same sentence that came after a day of silence is new
    @Test fun aNotificationRepostedForDaysCountsOnce() {
        val hour = 3_600_000L
        val b = LearnBuffer()
        assertTrue(b.capture(rec("stale", at = 0, text = "You have a coupon")))
        for (h in 1..48) assertFalse("$h", b.capture(rec("stale", at = h * hour, text = "You have a coupon")))
        assertEquals(1, b.pendingCount)
        assertTrue(b.capture(rec("stale", at = (48 + 24) * hour, text = "You have a coupon")))
        // The time that's due is the time that it first came out
        assertEquals("com.shop", b.due(LearnTuning.DUE_AGE_MS, { true }))
    }

    // hashCode will take "Aa" and "BB" as the same sentence; the fingerprints don't exist now
    @Test fun differentTextsWithTheSameHashCodeAreBothKept() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val b = LearnBuffer()
        assertTrue(b.capture(rec("k", title = "t", text = "Aa")))
        assertTrue(b.capture(rec("k", title = "t", text = "BB")))
        assertEquals(2, b.pendingCount)
    }

    @Test fun textIsCappedAtCapture() {
        val b = LearnBuffer()
        b.capture(rec("a", title = "t".repeat(500), text = "x".repeat(900)))
        val e = b.begin("com.shop").single()
        assertEquals(LearnTuning.TITLE_MAX, e.title.length)
        assertEquals(LearnTuning.TEXT_MAX, e.text.length)
    }

    @Test fun dueByCountOrAge() {
        val b = LearnBuffer()
        repeat(LearnTuning.DUE_COUNT - 1) { b.capture(rec("k$it", at = 1_000)) }
        assertNull(b.due(1_000, { true }))
        assertNull(b.due(1_000 + LearnTuning.DUE_AGE_MS - 1, { true }))
        assertEquals("com.shop", b.due(1_000 + LearnTuning.DUE_AGE_MS, { true }))
        b.capture(rec("last", at = 1_000))
        assertEquals("com.shop", b.due(1_000, { true }))
        assertNull(b.due(1_000) { it != "com.shop" })
    }

    @Test fun oldestDueAppGoesFirstAndBatchIsBounded() {
        val b = LearnBuffer()
        repeat(20) { b.capture(rec("s$it", at = 100L + it)) }
        b.capture(rec("m", pkg = "com.mall", at = 50))
        assertEquals("com.mall", b.due(50 + LearnTuning.DUE_AGE_MS, { true }))
        val batch = b.begin("com.shop")
        assertEquals(LearnTuning.BATCH_MAX, batch.size)
        assertEquals((0 until LearnTuning.BATCH_MAX).map { "s$it" }, batch.map { it.key })
        assertEquals(LearnBuffer.Summary(21, 9), b.state.value)
    }

    @Test fun abortFailFinish() {
        val b = LearnBuffer()
        b.capture(rec("a")); b.capture(rec("b"))
        b.begin("com.shop")
        b.abort()
        assertEquals(2, b.pendingCount)
        val batch = b.begin("com.shop")
        assertEquals(2, b.fail())
        assertEquals(LearnBuffer.Summary(0, 0), b.state.value)
        b.capture(rec("c")); b.capture(rec("d"))
        val again = b.begin("com.shop")
        b.finish(mapOf(again[0].seq to setOf("k1")))
        assertEquals(LearnBuffer.Summary(2, 0), b.state.value)
        assertTrue(batch.isNotEmpty())
        // No text left after summation
        assertTrue(b.sending().isEmpty())
    }

    @Test fun outcomeGoesToTheLatestEventOfTheKeyOnce() {
        val b = LearnBuffer()
        b.capture(rec("a", text = "one"))
        b.capture(rec("a", text = "two"))
        assertTrue(b.outcome("a", LearnOutcome.Opened).isEmpty())
        val sent = b.begin("com.shop")
        assertEquals(listOf(LearnOutcome.None, LearnOutcome.Opened), sent.map { it.outcome })
        // The results have been kept intact
        b.outcome("a", LearnOutcome.Dismissed)
        assertEquals(LearnOutcome.Opened, b.sending().last().outcome)
        assertTrue(b.outcome("missing", LearnOutcome.Opened).isEmpty())
    }

    @Test fun lateOutcomeOnDistilledEventReturnsItsTopics() {
        val b = LearnBuffer()
        b.capture(rec("a"))
        val e = b.begin("com.shop").single()
        b.outcome("a", LearnOutcome.None)
        b.finish(mapOf(e.seq to setOf("k1", "k2")))
        assertEquals(setOf("k1", "k2"), b.outcome("a", LearnOutcome.Dismissed))
        assertTrue(b.outcome("a", LearnOutcome.Opened).isEmpty())
        b.capture(rec("z"))
        val z = b.begin("com.shop").single()
        b.finish(mapOf(z.seq to setOf("k1")))
        b.forgetTopics(setOf("k1"))
        assertTrue(b.outcome("z", LearnOutcome.Opened).isEmpty())
    }

    // The subject was taken to another: it was not cut off by the trigger before it was sent to the one that was put in
    @Test fun eventsOfAMergedTopicPointAtTheTopicItWentInto() {
        val b = LearnBuffer()
        b.capture(rec("a")); b.capture(rec("z"))
        val (a, z) = b.begin("com.shop")
        b.finish(mapOf(a.seq to setOf("k1", "k2"), z.seq to setOf("k3")))
        b.remapTopic("k1", "k2")
        b.remapTopic("k3", "k4")
        assertEquals(setOf("k2"), b.outcome("a", LearnOutcome.Opened))
        assertEquals(setOf("k4"), b.outcome("z", LearnOutcome.Dismissed))
    }

    // The "Speaker" line follows the event
    @Test fun theSpeakerTitleMarkTravelsWithTheEvent() {
        val b = LearnBuffer()
        b.capture(rec("a").copy(group = true, titleIsSpeaker = true))
        b.capture(rec("b"))
        assertEquals(listOf(true, false), b.begin("com.shop").map { it.titleIsSpeaker })
    }

    // The notification was crossed off after it was recognized as being in a state: its events were removed, and earlier unrelated feedback was not found on the same key
    @Test fun dismissingAWithdrawnStatusDisplayDoesNotReachAnOlderEventOfTheKey() {
        val b = LearnBuffer()
        b.capture(rec("shared", at = 1_000, text = "Regular notice an hour ago"))
        val old = b.begin("com.shop").single()
        b.finish(mapOf(old.seq to setOf("k1")))
        repeat(3) { i -> b.capture(rec("shared", at = 3_600_000L + i * 2_000L, text = "${300 - i * 10}, turn right behind the rice")) }
        assertTrue(b.forgetKey("shared", 3_600_000L - 60_000L))
        assertTrue(b.outcome("shared", LearnOutcome.Dismissed).isEmpty())
        // Just this once: this key takes another one and then it's normal
        b.forgetKey("shared", 7_200_000L)
        b.capture(rec("shared", at = 9_000_000L, text = "New normal notice"))
        val next = b.begin("com.shop").single()
        b.finish(mapOf(next.seq to setOf("k2")))
        assertEquals(setOf("k2"), b.outcome("shared", LearnOutcome.Opened))
    }

    @Test fun evictsDistilledFirstThenOldestPending() {
        val b = LearnBuffer(capacity = 3)
        b.capture(rec("a")); b.capture(rec("b"))
        b.begin("com.shop"); b.finish(emptyMap())
        b.capture(rec("c")); b.capture(rec("d")); b.capture(rec("e"))
        assertEquals(LearnBuffer.Summary(3, 3), b.state.value)
        b.capture(rec("f"))
        assertEquals(listOf("d", "e", "f"), b.begin("com.shop").map { it.key })
    }

    @Test fun purgeAndClear() {
        val b = LearnBuffer()
        b.capture(rec("a")); b.capture(rec("b", pkg = "com.chat"))
        b.purge { it != "com.chat" }
        assertEquals(LearnBuffer.Summary(1, 1), b.state.value)
        b.clear()
        assertEquals(LearnBuffer.Summary(0, 0), b.state.value)
    }
}
