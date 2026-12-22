package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.tool.Verb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EachLoopDetectorTest {
    private fun EachLoopDetector.feedAll(verbs: List<Verb>, ok: Boolean = true): List<Boolean> =
        verbs.map { feed(it, ok) }

    @Test fun openActBackThreeTimesFiresOnceAtTheNinth() {
        val d = EachLoopDetector()
        val rounds = List(4) { listOf(Verb.Observe, Verb.Tap, Verb.Back) }.flatten()
        val fired = d.feedAll(rounds)
        assertEquals(fired.indices.filter { fired[it] }, listOf(8))
    }

    @Test fun tapWaitBackThreeTimesFiresOnceAtTheNinth() {
        val d = EachLoopDetector()
        // Work article by article on loading back, etc.: wait continuously streak (satisfaction of do_each.md to example of waiting)
        val rounds = List(4) { listOf(Verb.Tap, Verb.Wait, Verb.Back) }.flatten()
        val fired = d.feedAll(rounds)
        assertEquals(listOf(8), fired.indices.filter { fired[it] })
    }

    @Test fun tapBackPairFiresAtTheSixth() {
        val d = EachLoopDetector()
        val fired = d.feedAll(List(4) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun feedScrollingNeverFires() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(6) { listOf(Verb.Observe, Verb.Scroll) }.flatten()).any { it })
    }

    @Test fun twoScreenCompareNeverFires() {
        val d = EachLoopDetector()
        // There must be exactly one Back and at least one Tap in the motif: [Observe, Back] does not contain Tap and does not trigger
        assertFalse(d.feedAll(List(4) { listOf(Verb.Observe, Verb.Back) }.flatten()).any { it })
    }

    @Test fun failureBreaksTheStreak() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
        assertFalse(d.feed(Verb.Tap, false))
        // Refilling 3 after failure
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun usedDoEachDisarms() {
        val d = EachLoopDetector()
        d.feed(Verb.DoEach, true)
        assertFalse(d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
    }

    @Test fun nonScreenVerbBreaksTheStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.feed(Verb.WebSearch, true)
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun resetClearsHalfFormedStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.reset()
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }
}
