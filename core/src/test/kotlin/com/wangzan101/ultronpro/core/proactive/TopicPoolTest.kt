package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneOffset
import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicPoolTest {
    private val zone = ZoneOffset.UTC
    private val day = LearnTuning.DAY_MS
    private val t0 = 20_000 * day + 3_600_000L

    private fun ev(i: Int, at: Long = t0, pkg: String = "com.shop", outcome: LearnOutcome = LearnOutcome.None) =
        LearnEvent(i.toLong(), "k$i", pkg, at, "", "", outcome)

    private fun new(vararg idx: Int, kind: TopicKind = TopicKind.Shopping, label: String = "running shoes") =
        LearnSignal(idx.toList(), newKind = kind, newLabel = label)

    @Test fun evidenceIsPerAppAndDayNotPerEvent() {
        val p = TopicPool()
        // The same day, the 10 Apps count only one
        val events = (0 until 10).map { ev(it, at = t0 + it * 60_000L) }
        val r = p.apply("com.shop", events, listOf(new(*(0 until 10).toList().toIntArray())), t0 + day / 2, zone)
        val t = p.all().single()
        assertEquals(1, t.evidenceCount)
        assertEquals(mapOf("com.shop" to listOf(20_000L)), t.evidence)
        assertEquals(1, r.applied)
        assertEquals((0 until 10).toSet(), r.byEvent.keys)
        assertFalse(t.established)
        // Next day: two evidence established
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = t.id)), t0 + day, zone)
        val t2 = p[t.id]!!
        assertEquals(2, t2.evidenceCount)
        assertEquals(2, t2.days)
        assertTrue(t2.established)
        assertEquals(t0 + day, t2.lastSeenMs)
        assertEquals(t0 + day / 2, t2.firstSeenMs)
    }

    @Test fun secondAppSameDayIsMoreEvidenceButNotEstablished() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        p.apply("com.mall", listOf(ev(0, pkg = "com.mall")), listOf(new(0)), t0, zone)
        val t = p.all().single()
        assertEquals(2, t.apps)
        assertEquals(2, t.evidenceCount)
        assertEquals(1, t.days)
        assertFalse(t.established)
    }

    // Which App is recorded by which App is only given by the caller: nothing in the reply is affected
    @Test fun replyCannotAttributeEvidenceToAnotherApp() {
        val p = TopicPool()
        val parsed = NoticeLearn.parse(
            """{"signals":[{"ids":["n1"],"app":"com.bank","package":"com.bank","new":{"kind":"interest","label":"Hiking","app":"com.bank"}}]}""",
            1, emptyList(),
        )!!
        //The package names written on the event are not counted: only the package names of this batch are recognized
        p.apply("com.shop", listOf(ev(0, pkg = "com.bank")), parsed.signals, t0, zone)
        assertEquals(setOf("com.shop"), p.all().single().evidence.keys)
    }

    @Test fun sameKindAndNormalizedLabelIsAReference() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "Running Shoes")), t0, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "ｒｕｎｎｉｎｇ　shoes")), t0 + day, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "runningshoes")), t0 + day, zone)
        assertEquals(1, p.all().size)
        assertEquals("Running Shoes", p.all().single().label)
        // Different types are another topic
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, kind = TopicKind.Interest, label = "running shoes")), t0, zone)
        assertEquals(2, p.all().size)
        // There's only one new topic in the same response with the same name
        val q = TopicPool()
        q.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "Tea"), new(1, label = "tea")), t0, zone)
        assertEquals(1, q.all().size)
    }

    @Test fun outcomesAreCountedOncePerEventAndTopic() {
        val p = TopicPool()
        val events = listOf(ev(0, outcome = LearnOutcome.Opened), ev(1, outcome = LearnOutcome.Dismissed), ev(2))
        // Both of the same responses were on the same page: the same notifications were not repeated
        p.apply("com.shop", events, listOf(new(0, 1, 2), new(0, 1)), t0, zone)
        val id = p.all().single().id
        assertEquals(1, p[id]!!.opened)
        assertEquals(1, p[id]!!.dismissed)
        assertTrue(p.addOutcome(setOf(id, "gone"), LearnOutcome.Opened))
        assertEquals(2, p[id]!!.opened)
        assertFalse(p.addOutcome(setOf("gone"), LearnOutcome.Dismissed))
    }

    @Test fun deletedTopicIsNotResurrected() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        val id = p.all().single().id
        assertTrue(p.delete(id))
        val r = p.apply("com.shop", listOf(ev(0)), listOf(LearnSignal(listOf(0), topicId = id)), t0, zone)
        assertTrue(p.all().isEmpty())
        assertEquals(1, r.missing)
        assertTrue(r.byEvent.isEmpty())
    }

    @Test fun strengthAndRetention() {
        val t = ObservedTopic("a", TopicKind.Interest, "x", t0, t0, mapOf("p" to listOf(1L, 2L), "q" to listOf(2L)), opened = 2, dismissed = 4)
        assertEquals(3 + 2 * LearnTuning.OPENED_BONUS - 4 * LearnTuning.DISMISSED_PENALTY, t.strength, 1e-9)
        assertEquals(1.0, t.retention(t0), 1e-9)
        val s = LearnTuning.STABILITY_DAYS * (1 + t.strength)
        assertEquals(exp(-10 / s), t.retention(t0 + 10 * day), 1e-9)
        // It's not less than 0
        assertEquals(0.0, t.copy(dismissed = 100).strength, 0.0)
        // I'm not going to forget it
        val weak = t.copy(evidence = mapOf("p" to listOf(1L)), opened = 0, dismissed = 0)
        assertTrue(weak.retention(t0 + 20 * day) < t.retention(t0 + 20 * day))
    }

    @Test fun maintenanceForgetsFadedTopics() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "old")), t0, zone)
        repeat(5) { d -> p.apply("com.shop", listOf(ev(0, at = t0 + d * day)), listOf(new(0, label = "strong")), t0 + d * day, zone) }
        assertEquals(5, p.all().first { it.label == "strong" }.days)
        // One piece of evidence: S = 14 days, retention less than 0.1 requires ln(10)×14 ≈ 32 days
        assertTrue(p.maintain(t0 + 30 * day).isEmpty())
        val dropped = p.maintain(t0 + 33 * day)
        assertEquals(1, dropped.size)
        assertEquals(listOf("strong"), p.all().map { it.label })
    }

    @Test fun capEvictsLowestScoreFirst() {
        val p = TopicPool()
        repeat(LearnTuning.POOL_CAP) { i -> p.apply("com.shop", listOf(ev(0, at = t0 + i)), listOf(new(0, label = "t$i")), t0 + i, zone) }
        // Let t5 become strong
        val strong = p.all().first { it.label == "t5" }.id
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = strong)), t0 + day, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "newcomer")), t0 + day, zone)
        assertEquals(LearnTuning.POOL_CAP, p.all().size)
        assertNull(p.all().firstOrNull { it.label == "t0" }) // The oldest, the weakest are squeezed out
        assertTrue(p.all().any { it.label == "t5" })
        assertTrue(p.all().any { it.label == "newcomer" })
    }

    @Test fun daysPerAppAreCapped() {
        var ev: Map<String, List<Long>> = emptyMap()
        repeat(80) { ev = TopicPool.addDays(ev, "p", listOf(it.toLong())) }
        assertEquals((20L until 80L).toList(), ev.getValue("p"))
        repeat(LearnTuning.APPS_PER_TOPIC + 3) { ev = TopicPool.addDays(ev, "a$it", listOf(100L + it)) }
        assertEquals(LearnTuning.APPS_PER_TOPIC, ev.size)
        assertFalse("p" in ev) // The longest App ever appeared
    }

    @Test fun clearAppRemovesItsEvidenceAndOrphans() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "only shop")), t0, zone)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "both")), t0, zone)
        p.apply("com.mall", listOf(ev(0, pkg = "com.mall")), listOf(new(0, label = "both")), t0, zone)
        val dropped = p.clearApp("com.shop")
        assertEquals(1, dropped.size)
        assertEquals(listOf("both"), p.all().map { it.label })
        assertEquals(setOf("com.mall"), p.all().single().evidence.keys)
    }

    @Test fun sensitiveTopicsFollowTheSwitch() {
        val p = TopicPool()
        val flagged = LearnSignal(listOf(0), newKind = TopicKind.Interest, newLabel = "diabetes", sensitive = true)
        // Closed: New topics marked as sensitive will not be accepted
        assertEquals(1, p.apply("com.health", listOf(ev(0)), listOf(flagged), t0, zone).missing)
        assertTrue(p.all().isEmpty())
        // On: Take it and carry the mark
        p.apply("com.health", listOf(ev(0)), listOf(flagged), t0, zone, allowSensitive = true)
        val t = p.all().single()
        assertTrue(t.sensitive)
        // Quote it when it is closed, or create a new topic with the same name without any evidence.
        val r = p.apply("com.health", listOf(ev(0, at = t0 + day)),
            listOf(LearnSignal(listOf(0), topicId = t.id), new(0, kind = TopicKind.Interest, label = "Diabetes")), t0 + day, zone)
        assertEquals(2, r.missing)
        assertEquals(1, p[t.id]!!.evidenceCount)
        // When it is closed, if you click on/cross it out later, you will not add to the sensitive topics.
        assertFalse(p.addOutcome(setOf(t.id), LearnOutcome.Opened))
        assertEquals(0, p[t.id]!!.opened)
        assertTrue(p.addOutcome(setOf(t.id), LearnOutcome.Opened, allowSensitive = true))
        assertEquals(1, p[t.id]!!.opened)
        // And when it's closed, you don't show it to the model
        assertTrue(p.strongest(t0).isEmpty())
        assertEquals(1, p.strongest(t0, includeSensitive = true).size)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(setOf(t.id), p.deleteSensitive())
        assertEquals(listOf("running shoes"), p.all().map { it.label })
    }

    // All that you can see is the limit: this batch of Apps has been in front of it, even if it's weak, or it can't see the one that's there when it pushes the same thing, but only one more
    @Test fun theBatchAppsOwnTopicsAreShownFirst() {
        val p = TopicPool()
        // Five other App topics, each with two days of proof
        for (i in 0 until 5) {
            p.apply("com.news", listOf(ev(0, pkg = "com.news")), listOf(new(0, label = "news $i")), t0, zone)
            p.apply("com.news", listOf(ev(0, at = t0 + day, pkg = "com.news")), listOf(new(0, label = "news $i")), t0 + day, zone)
        }
        // This is a two-day issue of App
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "running shoes"), new(1, label = "tents")), t0, zone)
        val now = t0 + day
        // Don’t say which app it is: just press intensity, the three positions are all for other apps.
        assertTrue(p.strongest(now, limit = 3).all { it.label.startsWith("news") })
        // Yes, it's both in front of it; the rest of it is in the order of strength
        val shown = p.strongest(now, limit = 3, packageName = "com.shop")
        assertEquals(setOf("running shoes", "tents"), shown.take(2).map { it.label }.toSet())
        assertTrue(shown[2].label.startsWith("news"))
        // When the location is enough, there will be more than one
        assertEquals(7, p.strongest(now, packageName = "com.shop").size)
        // It's like nothing's ever pushed
        assertEquals(p.strongest(now, limit = 3), p.strongest(now, limit = 3, packageName = "com.other"))
        // Only two-thirds of the App:s have more than their own topic, and the rest of them are the strongest, not the rest of the Apps
        // "tents" added two days, and became the strongest
        p.apply("com.shop", listOf(ev(0, at = t0 - day)), listOf(new(0, label = "tents")), now, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "tents")), now, zone)
        val news = p.strongest(now, limit = 3, packageName = "com.news")
        assertEquals(listOf(true, true, false), news.map { it.label.startsWith("news") })
        assertEquals("tents", news[2].label)
        // Six positions: four of its own, the fifth is the strongest of others, and the last one takes its turn according to strength.
        val six = p.strongest(now, limit = 6, packageName = "com.news")
        assertEquals(listOf(true, true, true, true, false, true), six.map { it.label.startsWith("news") })
        assertEquals("tents", six[4].label)
    }

    @Test fun dataRoundTrip() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0, outcome = LearnOutcome.Opened)), listOf(new(0)), t0, zone)
        val back = TopicPool(p.data())
        assertEquals(p.all(), back.all())
        back.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "other")), t0, zone)
        assertEquals(2, back.all().map { it.id }.toSet().size)
    }

    // The subject id is not used: new topics are not on the list (process is gone, disk failed), rereading old ones and then starting again cannot get the same id
    // It's probably just another place where we can remember that id, and it's connected to the irrelevant
    @Test fun idsAreNotReusedAfterALostSave() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "kept")), t0, zone)
        val saved = p.data()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "lost")), t0, zone)
        val lost = p.all().first { it.label == "lost" }.id
        val back = TopicPool(saved)
        back.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "later")), t0, zone)
        assertTrue(lost !in back.all().map { it.id })
        // The whole pool is gone, and so is the whole thing
        val fresh = TopicPool()
        fresh.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "again")), t0, zone)
        assertTrue(fresh.all().single().id !in p.all().map { it.id })
    }

    // For id and already made a collision, just one more
    @Test fun aCollidingNewIdIsNotUsed() {
        val ids = ArrayDeque(listOf("a", "a", "a", "b"))
        val p = TopicPool(newId = { ids.removeFirst() })
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "one"), new(1, label = "two")), t0, zone)
        assertEquals(mapOf("one" to "a", "two" to "b"), p.all().associate { it.label to it.id })
    }

    // One reply to one topic is a day at most: a few pieces of the same subject that cross the midnight line, and none of them can be "established" by a single judgment
    @Test fun oneReplyCountsAsOneDayPerTopic() {
        val events = listOf(ev(0, at = t0), ev(1, at = t0 + day))
        val p = TopicPool()
        p.apply("com.shop", events, listOf(new(0, 1)), t0 + day, zone)
        // On the latest day of the quoted notice
        assertEquals(mapOf("com.shop" to listOf(20_001L)), p.all().single().evidence)
        assertFalse(p.all().single().established)
        // I'm gonna break it down to two new topics, one day each
        val q = TopicPool()
        q.apply("com.shop", events, listOf(new(0), new(1)), t0 + day, zone)
        assertEquals(mapOf("com.shop" to listOf(20_001L)), q.all().single().evidence)
        // A reference to an existing one and a new one with the same name are also counted together.
        val r = TopicPool()
        r.apply("com.shop", listOf(ev(0, at = t0 - 5 * day)), listOf(new(0)), t0 - 5 * day, zone)
        val id = r.all().single().id
        val applied = r.apply("com.shop", events, listOf(LearnSignal(listOf(0), topicId = id), new(1)), t0 + day, zone)
        assertEquals(listOf(19_995L, 20_001L), r[id]!!.evidence.getValue("com.shop"))
        assertEquals(2, applied.applied)
        assertEquals(mapOf(0 to setOf(id), 1 to setOf(id)), applied.byEvent)
        assertEquals(t0 + day, r[id]!!.lastSeenMs)
    }

    // The day of the evidence is the day of the notice, not the day of judgment: the notice of the same day is divided into two days or one day
    @Test fun judgingOnAnotherDayAddsNoDay() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0, at = t0)), listOf(new(0)), t0, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + 60_000L)), listOf(new(0)), t0 + day, zone)
        assertEquals(1, p.all().single().days)
        assertFalse(p.all().single().established)
    }

    // The subject that the user has deleted alone is no longer learned: no new subject with the same name, regardless of which type, case and blank; other names are always received
    @Test fun aDeletedTopicNameIsNotLearnedAgain() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertTrue(p.delete(p.all().single().id))
        assertEquals(1, p.blockedCount)
        val r = p.apply("com.shop", listOf(ev(0), ev(1), ev(2)),
            listOf(new(0), new(1, kind = TopicKind.Interest, label = " Running  SHOES "), new(2, label = "trail shoes")), t0 + 1, zone)
        assertEquals(listOf("trail shoes"), p.all().map { it.label })
        assertEquals(2, r.blocked)
        assertEquals(1, r.applied)
        assertEquals(0, r.missing)
        assertEquals(setOf(2), r.byEvent.keys)
        // All that's left is the fingerprints, the name that wasn't deleted; read it back and stop it
        val data = p.data()
        assertEquals(listOf(TopicPool.fingerprint("running shoes")), data.blocked)
        assertFalse(data.toString().contains("running shoes", ignoreCase = true))
        val back = TopicPool(data)
        back.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + 2, zone)
        assertEquals(listOf("trail shoes"), back.all().map { it.label })
        // You can learn again after you re-permit
        assertTrue(back.allowAgain())
        assertFalse(back.allowAgain())
        back.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + 3, zone)
        assertEquals(listOf("trail shoes", "running shoes"), back.all().map { it.label })
    }

    // The same name is the same as usual: first known, new name is not deleted
    @Test fun aKeptTopicWithABlockedNameKeepsWorking() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0), new(1, kind = TopicKind.Interest)), t0, zone)
        val (shopping, interest) = p.all()
        assertTrue(p.delete(shopping.id))
        // The same name, the other one, is still there: the model again
        val r = p.apply("com.mail", listOf(ev(0, at = t0 + day, pkg = "com.mail")), listOf(new(0, kind = TopicKind.Interest)), t0 + day, zone)
        assertEquals(1, r.applied)
        assertEquals(0, r.blocked)
        assertEquals(setOf("com.shop", "com.mail"), p[interest.id]!!.evidence.keys)
        // The one that's been deleted won't come back
        assertEquals(1, p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + day, zone).blocked)
        assertEquals(1, p.all().size)
    }

    // Only a single deletion is a "no more record": emptying, removing a App, removing sensitive, forgotten, and a full number of crowded ones
    @Test fun onlyASingleDeleteBlocksAName() {
        val cleared = TopicPool()
        cleared.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        cleared.clear()
        val byApp = TopicPool()
        byApp.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(1, byApp.clearApp("com.shop").size)
        val sensitive = TopicPool()
        sensitive.apply("com.shop", listOf(ev(0)), listOf(new(0).copy(sensitive = true)), t0, zone, allowSensitive = true)
        assertEquals(1, sensitive.deleteSensitive().size)
        val faded = TopicPool()
        faded.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(1, faded.maintain(t0 + 400 * day).size)
        for (p in listOf(cleared, byApp, sensitive, faded)) {
            assertEquals(0, p.blockedCount)
            assertTrue(p.all().isEmpty())
            p.apply("com.shop", listOf(ev(0, at = t0 + 400 * day)), listOf(new(0)), t0 + 400 * day, zone, allowSensitive = true)
            assertEquals(1, p.all().size)
        }
        // The clean-up was all a re-entry, but the names that were deleted were still in the past
        val both = TopicPool()
        both.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0), new(1, label = "tent")), t0, zone)
        both.delete(both.all().first { it.label == "tent" }.id)
        both.clear()
        assertEquals(1, both.blockedCount)
        // There's a ceiling on the list
        val many = TopicPool()
        repeat(LearnTuning.TOPIC_BLOCKED_CAP + 3) { i ->
            many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic $i")), t0, zone)
            many.delete(many.all().single().id)
        }
        assertEquals(LearnTuning.TOPIC_BLOCKED_CAP, many.blockedCount)
        assertEquals(0, many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic 0")), t0, zone).blocked)
        assertEquals(1, many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic 5")), t0, zone).blocked)
    }

    // Old version (no "no more" list): read it
    // ---- The user merges one topic into another ----

    /**
     * For two topics with similar statements, return the id of (a, b). a「trail shoes」: com.shop Two days (yesterday, today), click on 1, cross out 1.
     * b「running shoes」: com.shop today, com.mall tomorrow, click 1.
     */
    private fun twins(p: TopicPool): Pair<String, String> {
        p.apply("com.shop", listOf(ev(0, at = t0 - day, outcome = LearnOutcome.Opened)), listOf(new(0, label = "trail shoes")), t0 - day, zone)
        p.apply("com.shop", listOf(ev(0, outcome = LearnOutcome.Dismissed), ev(1)), listOf(new(0, label = "trail shoes"), new(1)), t0, zone)
        p.apply("com.mall", listOf(ev(0, at = t0 + day, pkg = "com.mall", outcome = LearnOutcome.Opened)), listOf(new(0)), t0 + day, zone)
        val (a, b) = p.all()
        return a.id to b.id
    }

    @Test fun mergingAddsOneTopicsEvidenceToTheOther() {
        val p = TopicPool()
        val (a, b) = twins(p)
        assertTrue(p.merge(a, b))
        val t = p.all().single()
        assertEquals(b, t.id)
        assertEquals("running shoes", t.label)
        assertEquals(TopicKind.Shopping, t.kind)
        // The same App, the same day only one on both sides
        assertEquals(mapOf("com.shop" to listOf(19_999L, 20_000L), "com.mall" to listOf(20_001L)), t.evidence)
        assertEquals(3, t.days)
        assertTrue(t.established)
        assertEquals(2, t.opened)
        assertEquals(1, t.dismissed)
        assertEquals(t0 - day, t.firstSeenMs)
        assertEquals(t0 + day, t.lastSeenMs)
        // ♪ Has been lost, same, no ♪ ♪ Do nothing ♪
        assertFalse(p.merge(a, b))
        assertFalse(p.merge(b, b))
        assertFalse(p.merge(b, "nope"))
        assertEquals(t, p.all().single())
        // And it's not deleted: no more "record"
        assertEquals(0, p.blockedCount)
    }

    // The name that goes off, the model goes up (however, case and blank): the one that goes in and is quoted, no different
    @Test fun aMergedAwayNameIsCountedOnTheTopicItWentInto() {
        val p = TopicPool()
        val (a, b) = twins(p)
        p.merge(a, b)
        val r = p.apply("com.shop", listOf(ev(0, at = t0 + 2 * day), ev(1, at = t0 + 2 * day)),
            listOf(new(0, kind = TopicKind.Interest, label = " Trail  SHOES "), new(1, label = "tents")), t0 + 2 * day, zone)
        assertEquals(setOf(b), r.byEvent.getValue(0))
        assertEquals(2, r.applied)
        assertEquals(listOf("running shoes", "tents"), p.all().map { it.label })
        assertEquals(20_002L, p[b]!!.evidence.getValue("com.shop").last())
        // And the request that was made in the meantime, the one that was quoted in the response or dropped, the id:, was also counted on the one that was in it
        val late = p.apply("com.mall", listOf(ev(0, at = t0 + 3 * day, pkg = "com.mall")), listOf(LearnSignal(listOf(0), topicId = a)), t0 + 3 * day, zone)
        assertEquals(1, late.applied)
        assertEquals(0, late.missing)
        assertEquals(20_003L, p[b]!!.evidence.getValue("com.mall").last())
        // Only the fingerprints were left, the name that wasn't lost; the file was kept and read it back
        val data = p.data()
        assertEquals(mapOf(TopicPool.fingerprint("trail shoes") to b), data.merged)
        assertFalse(data.toString().contains("trail", ignoreCase = true))
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val back = TopicPool(json.decodeFromString(TopicPoolData.serializer(), json.encodeToString(TopicPoolData.serializer(), data)))
        back.apply("com.shop", listOf(ev(0, at = t0 + 4 * day)), listOf(new(0, label = "trail shoes")), t0 + 4 * day, zone)
        assertEquals(listOf("running shoes", "tents"), back.all().map { it.label })
        assertEquals(20_004L, back[b]!!.evidence.getValue("com.shop").last())
        assertEquals(data.merged, back.data().merged)
    }

    // And then a few times: the one who followed the name to the last and went in; the one who was deleted and entered it alone and no longer remembers it
    @Test fun mergedNamesFollowLaterMergesAndAreBlockedWithTheTopic() {
        val p = TopicPool()
        val four = listOf(new(0, label = "a"), new(1, label = "b"), new(2, label = "c"), new(3, label = "d"))
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)), four, t0, zone)
        val (a, b, c, d) = p.all().map { it.id }
        assertTrue(p.merge(a, b))
        assertTrue(p.merge(b, c))
        assertEquals(mapOf(TopicPool.fingerprint("a") to c, TopicPool.fingerprint("b") to c), p.data().merged)
        // The first one to be quoted in transit: follow c
        val late = p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = a)), t0 + day, zone)
        assertEquals(setOf(c), late.byEvent.getValue(0))
        // Delete the names of c:a, b, c; d is not affected
        assertTrue(p.delete(c))
        assertEquals(3, p.blockedCount)
        assertTrue(p.data().merged.isEmpty())
        val r = p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)), four, t0 + day, zone)
        assertEquals(3, r.blocked)
        assertEquals(1, r.applied)
        assertEquals(listOf(d), p.all().map { it.id })
        // We can learn again after re-enactment
        assertTrue(p.allowAgain())
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "a")), t0 + day, zone)
        assertEquals(listOf("d", "a"), p.all().map { it.label })
    }

    // "No more recording" and "no more" are two decisions on the same name, and then we do the same; and the subject that goes in is not deleted alone, but cleared, and the name can be reticked
    @Test fun aNameIsEitherBlockedOrMergedWhicheverTheUserDidLast() {
        val three = listOf(new(0), new(1, kind = TopicKind.Interest), new(2, label = "tents"))
        // Two names: one: delete one, and then add the one that's left
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2)), three, t0, zone)
        val (shopping, interest, tents) = p.all().map { it.id }
        assertTrue(p.delete(shopping))
        assertTrue(p.merge(interest, tents))
        assertEquals(0, p.blockedCount)
        val r = p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0)), t0 + day, zone)
        assertEquals(0, r.blocked)
        assertEquals(setOf(tents), r.byEvent.getValue(0))
        assertEquals(1, p.all().size)
        // The other name was deleted separately after the name was removed
        val q = TopicPool()
        q.apply("com.shop", listOf(ev(0), ev(1), ev(2)), three, t0, zone)
        val (s2, i2, t2) = q.all().map { it.id }
        assertTrue(q.merge(s2, t2))
        // The same name is the same type of photo that is used
        assertEquals(setOf(i2), q.apply("com.shop", listOf(ev(0)), listOf(new(0, kind = TopicKind.Interest)), t0, zone).byEvent.getValue(0))
        assertTrue(q.delete(i2))
        assertTrue(q.data().merged.isEmpty())
        assertEquals(1, q.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0)), t0 + day, zone).blocked)
        assertEquals(listOf(t2), q.all().map { it.id })
        // The subject that went in was cleared (not deleted): the alias did not count, the name could be read again, and it was not "not recorded."
        val c = TopicPool()
        val (a, b) = twins(c)
        c.merge(a, b)
        assertEquals(setOf(b), c.clearApp("com.shop") + c.clearApp("com.mall"))
        assertTrue(c.data().merged.isEmpty())
        assertEquals(0, c.blockedCount)
        c.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "trail shoes")), t0, zone)
        assertEquals(listOf("trail shoes"), c.all().map { it.label })
        // And so is the clean-up
        val e = TopicPool()
        val (x, y) = twins(e)
        e.merge(x, y)
        e.clear()
        assertTrue(e.data().merged.isEmpty())
        e.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "trail shoes")), t0, zone)
        assertEquals(listOf("trail shoes"), e.all().map { it.label })
    }

    // One is sensitive, and the end is sensitive (only becomes more serious); each App leaves a number of days, a single topic has a ceiling on App
    @Test fun mergingKeepsTheStricterFlagAndTheCaps() {
        val p = TopicPool()
        val diabetes = new(0, kind = TopicKind.Interest, label = "Diabetes")
        p.apply("com.health", listOf(ev(0, pkg = "com.health")), listOf(diabetes.copy(sensitive = true)), t0, zone, allowSensitive = true)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        val (sensitive, plain) = p.all().map { it.id }
        assertTrue(p.merge(sensitive, plain))
        assertTrue(p[plain]!!.sensitive)
        // When the sensitive inference is closed, the name that's dropped is not supported
        val r = p.apply("com.health", listOf(ev(0, at = t0 + day, pkg = "com.health")), listOf(diabetes), t0 + day, zone)
        assertEquals(1, r.missing)
        assertEquals(2, p[plain]!!.evidenceCount)
        // Upper limit: from there are 20 apps (one day each, the newer the later) and a shared app; into there are 5 updated apps and the shared app
        val cap = LearnTuning.APPS_PER_TOPIC
        val from = ObservedTopic("kx", TopicKind.Shopping, "x", 1, 2,
            (0 until cap - 1).associate { "com.a$it" to listOf(20_000L + it) } + ("com.same" to (0 until 60).map { 20_000L + it }))
        val into = ObservedTopic("ky", TopicKind.Shopping, "y", 3, 4,
            (0 until 5).associate { "com.b$it" to listOf(20_100L + it) } + ("com.same" to (30 until 90).map { 20_000L + it }))
        val q = TopicPool(TopicPoolData(topics = listOf(from, into)))
        assertTrue(q.merge("kx", "ky"))
        val e = q["ky"]!!.evidence
        assertEquals(cap, e.size)
        assertEquals((30 until 90).map { 20_000L + it }, e.getValue("com.same"))
        assertTrue((0 until 5).all { "com.b$it" in e })
        // The oldest 5 of the 19 from from give up their positions
        assertTrue((0 until 5).none { "com.a$it" in e })
        assertTrue((5 until cap - 1).all { "com.a$it" in e })
    }

    // Other topics listed when "incorporated": names are in front of the list, the rest by strength
    @Test fun lookAlikeNamesComeFirstWhenPickingWhereToMerge() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)),
            listOf(new(0, label = "AI programming tool"), new(1, label = "Camping equipment"), new(2, label = "ai Programming Assistant"), new(3, label = "Programming")), t0, zone)
        // One more day of evidence of camping equipment
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "Camping equipment")), t0 + day, zone)
        val all = p.all()
        val of = all.first { it.label == "AI programming tool" }
        assertEquals(listOf("ai Programming Assistant", "Programming", "Camping equipment"), TopicPool.mergeCandidates(of, all, t0 + day).map { it.label })
        // Not like it: by strength
        val camping = all.first { it.label == "Camping equipment" }
        assertEquals(3, TopicPool.mergeCandidates(camping, all, t0 + day).size)
        assertFalse(camping in TopicPool.mergeCandidates(camping, all, t0 + day))
    }

    @Test fun olderTopicFilesStillDecode() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        // The list is empty and not written in the document: this is the old version of the document
        val old = json.encodeToString(TopicPoolData.serializer(), TopicPoolData(topics = listOf(ObservedTopic("k1", TopicKind.Shopping, "running shoes", 1, 2))))
        assertFalse(old, "blocked" in old)
        assertFalse(old, "merged" in old)
        val p = TopicPool(json.decodeFromString(TopicPoolData.serializer(), old))
        assertEquals(listOf("running shoes"), p.all().map { it.label })
        assertEquals(0, p.blockedCount)
    }
}
