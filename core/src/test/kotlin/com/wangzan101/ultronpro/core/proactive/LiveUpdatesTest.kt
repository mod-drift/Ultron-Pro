package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.proactive.LiveUpdates.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesTest {
    private val t0 = 1_000_000_000L
    private fun post(key: String, at: Long, text: String, silent: Boolean = true, category: String? = null, pkg: String = "com.maps") =
        NoticeRecord(key, pkg, at, "Title", text, category = category, silent = silent)

    // A lot of Apps, all of which are sent with a single notice key: several separates in a minute, one user clicks and cuts -- not the same one re-issues
    @Test fun notificationsTheUserDealtWithOneByOneAreNotCountedAsOneBeingReposted() {
        val live = LiveUpdates()
        repeat(6) { i ->
            assertEquals(Verdict.Normal, live.observe(post("shared", t0 + i * 10_000L, "$i thing")))
            live.ended("shared")
        }
        // The same number as usual
        val other = LiveUpdates()
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive),
            (0 until 4).map { i -> other.observe(post("shared", t0 + i * 10_000L, "Thing $i")) })
        // The one that was marked as a state was crossed out: the next one of the same keys was a head count; it was reissued, and it was enough to recognize it
        other.ended("shared")
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive, Verdict.Live),
            (5 until 10).map { i -> other.observe(post("shared", t0 + i * 2_500L + 60_000L, "Turn right after ${i} meters")) })
        other.ended("nothing")
    }

    // Navigational broadcasts seen on a real machine: a normal, emptied notice, no class, silent, re-transmitting every two to three seconds, one change in distance is another word
    @Test fun aSilentNotificationRepostedEveryFewSecondsIsAStatusDisplay() {
        val live = LiveUpdates()
        val verdicts = (0 until 40).map { i -> live.observe(post("nav", t0 + i * 2_500L, "${300 - i * 5}, turn right behind the rice")) }
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive), verdicts.take(4))
        assertTrue(verdicts.drop(4).all { it == Verdict.Live })
        // Stopped and sent again before the quiet period: Still not accepted
        assertEquals(Verdict.Live, live.observe(post("nav", t0 + 39 * 2_500L + LiveUpdates.QUIET_MS - 1, "Near the destination")))
        // After long enough silence, the key comes back to the usual collection
        val later = t0 + 40 * 2_500L + 3 * LiveUpdates.QUIET_MS
        assertEquals(Verdict.Normal, live.observe(post("nav", later, "A new one")))
        // The other keys are not affected
        assertEquals(Verdict.Normal, live.observe(post("promo", t0 + 10_000L, "Full discount to the bill", pkg = "com.shop")))
    }

    // An isolated update does not count: a change in status once in a minute or more is a matter of course
    @Test fun spacedOutUpdatesAreOrdinaryNotifications() {
        val live = LiveUpdates()
        assertTrue((0 until 30).all { live.observe(post("order", t0 + it * 25_000L, "Order Status $it")) == Verdict.Normal })
    }

    // The notifications that will make a sound are much denser: the twelfth time in a minute
    @Test fun aNotificationThatAlertsNeedsFarMoreReposts() {
        val live = LiveUpdates()
        val verdicts = (0 until 14).map { live.observe(post("ticker", t0 + it * 4_000L, "$it", silent = false)) }
        assertTrue(verdicts.take(LiveUpdates.LOUD_POSTS - 1).all { it == Verdict.Normal })
        assertEquals(Verdict.BecameLive, verdicts[LiveUpdates.LOUD_POSTS - 1])
        assertEquals(Verdict.Live, verdicts.last())
        // Anything less than this is not counted (once every five seconds, twelve times a minute, up to twelve times in the window - slowed down to six seconds here)
        val slower = LiveUpdates()
        assertTrue((0 until 60).all { slower.observe(post("x", t0 + it * 6_000L, "$it", silent = false)) == Verdict.Normal })
    }

    // Chat without looking: A message from a session is updated once in a row as it is. (Conform style, type of message, unwritten by chat)
    @Test fun conversationsAreNeverTreatedAsStatusDisplays() {
        val styled = { at: Long -> NoticeRecord("c", "com.chat", at, "Group", "One sentence", listOf(NoticeMessage("Ace", "One sentence", at)), conversation = true, silent = true) }
        val byCategory = { at: Long -> post("m", at, "One sentence:", category = "msg") }
        val shaped = { at: Long -> NoticeRecord("q", "com.chat.other", at, "Group", "One sentence", sender = "Ace", group = true, silent = true) }
        for (make in listOf(styled, byCategory, shaped)) {
            val live = LiveUpdates()
            assertTrue((0 until 50).all { live.observe(make(t0 + it * 1_000L)) == Verdict.Normal })
        }
    }

    // It's not a lot of time to count
    @Test fun readingTheSamePostAgainDoesNotCount() {
        val live = LiveUpdates()
        repeat(20) { assertEquals(Verdict.Normal, live.observe(post("nav", t0, "300, turn right behind the rice"))) }
        assertEquals(Verdict.Normal, live.observe(post("nav", t0 + 1_000L, "290, turn right behind the rice")))
    }

    // Just remember the keys that were used recently
    @Test fun onlyTheMostRecentKeysAreRemembered() {
        val live = LiveUpdates(capacity = 2)
        repeat(3) { live.observe(post("a", t0 + it * 1_000L, "a$it")) }
        live.observe(post("b", t0, "b"))
        live.observe(post("c", t0, "c"))
        // a is squeezed out: counting from the beginning
        assertEquals(Verdict.Normal, live.observe(post("a", t0 + 3_000L, "a3")))
    }
}
