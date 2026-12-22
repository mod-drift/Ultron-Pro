package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.model.TokenEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContextTest {
    private fun numberedLines(message: String) = message.lines().filter { Regex("^\\d+\\. ").containsMatchIn(it) }

    @Test fun pinnedAlwaysIncluded() {
        val pinned = (1..6).map { mem("$it on top", pinned = true) }
        val block = MemoryContext.build(distractors(10) + pinned, goal = "Find out what weather is", lastUserTurn = null)
        assertEquals(MemoryContext.MAX_PINNED, block.usedIds.size)
        assertTrue(block.usedIds.all { id -> pinned.any { it.id == id } })
    }

    // The title of the paragraph given to the task says "The user told you": the article-by-article labels that ULTRON-PRO has drawn up by itself are not from the user
    @Test fun inferredMemoriesAreMarkedAsNotTheUsersWords() {
        val said = mem("The user order no cilantro")
        val own = mem("Users are often active around Zhang Jiang Road").let { it.copy(source = it.source.copy(type = MemoryContext.INFERRED)) }
        val lines = numberedLines(MemoryContext.build(listOf(said, own), goal = "Order a takeout", lastUserTurn = null, mode = MemoryContext.Mode.Full).message!!)
        assertTrue(lines.single { "Zhang Jianglu" in it }.endsWith("the user did not say this)"))
        assertTrue(lines.single { "Quisine" in it }.endsWith("The user order no cilantro"))
    }

    @Test fun pinnedPendingNotIncluded() {
        val p = mem("Top-of-the-board but not approved practices", kind = MemoryKind.procedure, status = MemoryStatus.pending, pinned = true)
        assertNull(MemoryContext.build(listOf(p), goal = "Whatever", lastUserTurn = null).message)
    }

    @Test fun relevantCappedAt8() {
        val relevant = (1..12).map { mem("Outgoing habit ${it}", keywords = listOf("Out of the way")) }
        val block = MemoryContext.build(distractors(30) + relevant, goal = "Order a takeout", lastUserTurn = null)
        assertEquals(MemoryContext.MAX_RELEVANT, block.usedIds.size)
        assertTrue(block.usedIds.all { id -> relevant.any { it.id == id } })
    }

    @Test fun proceduresOnlyApprovedAndCappedAt3() {
        val approved = (1..5).map { mem("Make sure the ${it}s are first compared to the takeout", kind = MemoryKind.procedure) }
        val pending = mem("We'll take the tickets at the takeout", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        val fact = mem("Delivery to company reception", keywords = listOf("Out of the way"))
        val block = MemoryContext.build(distractors(20) + approved + pending + fact, goal = "Takeout", lastUserTurn = null)
        val msg = block.message!!
        assertFalse(msg.contains("First, I'll take the tickets"))
        assertEquals(MemoryContext.MAX_PROCEDURES, block.usedIds.count { id -> approved.any { it.id == id } })
        assertTrue(fact.id in block.usedIds)
        val procSection = msg.substringAfter("Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):")
        assertEquals(3, numberedLines(procSection).size)
        assertTrue(numberedLines(procSection).all { it.contains("Let's make a comparison") })
        assertFalse(msg.substringBefore("Ways of doing things the user approved").contains("Let's make a comparison"))
    }

    @Test fun pinnedProceduresCountTowardCap() {
        val pinnedProcs = (1..2).map { mem("Top $it", kind = MemoryKind.procedure, pinned = true) }
        val approved = (1..3).map { mem("Make sure the ${it}s are first compared to the takeout", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(distractors(20) + pinnedProcs + approved, goal = "Takeout", lastUserTurn = null)
        assertTrue(pinnedProcs.all { it.id in block.usedIds })
        assertEquals(1, block.usedIds.count { id -> approved.any { it.id == id } })
    }

    @Test fun budgetRespected() {
        val filler = "Very".repeat(180)
        val relevant = (1..8).map { mem("Take-out $it$filler", keywords = listOf("Out of the way")) }
        val pinned = (1..4).map { mem("$it$filler top", pinned = true) }
        val block = MemoryContext.build(distractors(20) + relevant + pinned, goal = "Takeout", lastUserTurn = null)
        val msg = block.message!!
        assertTrue(TokenEstimate.of(msg) <= MemoryContext.MAX_TOKENS)
        // The last of the top: the four are all in place, and the only thing that's there is there to fit
        assertTrue(pinned.all { it.id in block.usedIds })
        assertTrue(block.usedIds.size in 5..6)
    }

    @Test fun budgetDropsLowestScoreFirst() {
        val filler = "Very".repeat(185)
        val strong = (1..3).map { mem("No cilantro $it$filler for takeout") }
        val weak = (1..5).map { mem("Take-out $it$filler", keywords = listOf("Out of the way")) }
        val block = MemoryContext.build(distractors(20) + weak + strong, goal = "No cilantro for takeout", lastUserTurn = null)
        assertTrue(TokenEstimate.of(block.message!!) <= MemoryContext.MAX_TOKENS)
        assertTrue(strong.all { it.id in block.usedIds })
        assertTrue(block.usedIds.size < 8)
    }

    @Test fun singleMemoryOneSharedTermUsed() {
        val only = mem("Users like coffee on weekends", keywords = listOf("Coffee"))
        assertEquals(listOf(only.id), MemoryContext.build(listOf(only), goal = "Get a cup of coffee", lastUserTurn = null).usedIds)
    }

    @Test fun belowMinScoreDropped() {
        // Each article carries the same search term: relevant, but the term is non-specific and scores below the threshold
        val same = (1..60).map { mem("Takeout ${it} Order", keywords = listOf("Out of the way")) }
        assertTrue(MemoryIndex(same).search("Out of the way", 1).single().second < MemoryContext.MIN_SCORE)
        val block = MemoryContext.build(same, goal = "Out of the way", lastUserTurn = null)
        assertNull(block.message)
        assertTrue(block.usedIds.isEmpty())
    }

    @Test fun lastUserTurnJoinsQuery() {
        val target = mem("The user's mother wrote in her tweets as mother", keywords = listOf("Mom", "Wessy"))
        val block = MemoryContext.build(distractors(10) + target, goal = "Send it over", lastUserTurn = "Send my mother the picture")
        assertEquals(listOf(target.id), block.usedIds)
    }

    @Test fun headerSaysCurrentRequestWins() {
        val block = MemoryContext.build(distractors(10) + mem("No cilantro for takeout"), goal = "I'll order some food. I'll put more cuisine on this one", lastUserTurn = null)
        assertTrue(block.message!!.startsWith("Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):"))
    }

    @Test fun proceduresOnlyBlockAlsoSaysCurrentRequestWins() {
        val block = MemoryContext.build(
            distractors(10) + mem("We'll have to make the price when we order the takeout", kind = MemoryKind.procedure), goal = "Takeout", lastUserTurn = null,
        )
        assertTrue(block.message!!.startsWith("Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):"))
    }

    @Test fun emptyGivesNull() {
        assertEquals(MemoryBlock(null, emptyList()), MemoryContext.build(emptyList(), goal = "Takeout", lastUserTurn = null))
        assertNull(MemoryContext.build(distractors(10), goal = "Takeout", lastUserTurn = null).message)
    }

    @Test fun usedIdsMatchListed() {
        val items = distractors(20) + listOf(
            mem("No cilantro for takeout", keywords = listOf("Out of the way")), mem("Delivery to company reception", keywords = listOf("Out of the way")),
            mem("The top family is located in Zhang Jiang", pinned = true),
            mem("We'll have to make the price when we order the takeout", kind = MemoryKind.procedure),
        )
        val block = MemoryContext.build(items, goal = "Takeout", lastUserTurn = null)
        val msg = block.message!!
        val listed = numberedLines(msg).map { it.substringAfter(". ") }
        val byId = items.associateBy { it.id }
        assertEquals(listed, block.usedIds.map { byId.getValue(it).content })
        assertEquals(4, block.usedIds.size)
    }
}
