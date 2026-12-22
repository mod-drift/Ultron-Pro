package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.model.TokenEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full memory injection (default of the product: if it can fit, it will not be left out, and if it cannot fit, it will be returned for retrieval).
 */
class MemoryContextFullModeTest {
    @Test fun fullGivesEveryActiveItem() {
        // It has nothing to do with the word goal and will be discarded by the search in the past.
        val items = (1..12).map { mem("No. No. ${it}: Users go hiking on weekends") }
        val block = MemoryContext.build(items, goal = "Get me a takeout", lastUserTurn = null, mode = MemoryContext.Mode.Full)
        assertEquals(items.map { it.id }.toSet(), block.usedIds.toSet())
        assertEquals(12, block.usedIds.size)
    }

    @Test fun autoGivesEveryItemWhenItFits() {
        val items = (1..30).map { mem("Factual article ${it}") }
        val block = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto)
        assertEquals(30, block.usedIds.size)
    }

    @Test fun autoFallsBackToRelevantWhenTooBig() {
        val filler = "Very".repeat(120)
        // Only former 8s say takeout: they should be picked up when returned to search, not because each one carries the same word and none is given
        val items = (1..120).map { mem("Article ${it} $filler", keywords = if (it <= 8) listOf("Out of the way") else emptyList()) }
        val block = MemoryContext.build(items, goal = "Takeout", lastUserTurn = null, mode = MemoryContext.Mode.Auto)
        assertTrue(block.usedIds.size in 1..MemoryContext.MAX_RELEVANT)
        val message = block.message
        assertNotNull(message)
        assertTrue(TokenEstimate.of(message!!) <= MemoryContext.MAX_TOKENS)
    }

    @Test fun fullBudgetFollowsTheContextWindow() {
        assertEquals(MemoryContext.FULL_MAX_TOKENS, MemoryContext.fullBudget(null))
        assertEquals(MemoryContext.FULL_MAX_TOKENS, MemoryContext.fullBudget(32_000))
        assertEquals(16_000, MemoryContext.fullBudget(256_000))
        assertEquals(MemoryContext.FULL_CAP_TOKENS, MemoryContext.fullBudget(1_000_000))
        // The ones that can't be left behind, the big ones will be given the same amount
        val filler = "Very".repeat(120)
        val items = (1..120).map { mem("Article ${it} $filler") }
        val small = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto, contextTokens = 64_000)
        val large = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto, contextTokens = 1_000_000)
        assertTrue(small.usedIds.size < items.size)
        assertEquals(items.size, large.usedIds.size)
    }

    @Test fun fullDropsOldestFactsBeforePinned() {
        val filler = "Very".repeat(120)
        val pinned = mem("Top address is Zhang Jiangtang $filler", pinned = true)
        val facts = (1..80).map { mem("Article ${it} $filler") }
        val block = MemoryContext.build(facts + pinned, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Full)
        assertTrue(pinned.id in block.usedIds)
        assertTrue(TokenEstimate.of(block.message!!) <= MemoryContext.FULL_MAX_TOKENS)
        assertTrue(block.usedIds.size < facts.size)
    }

    @Test fun pendingNeverInjected() {
        val pending = mem("Unapproved", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        assertNull(MemoryContext.build(listOf(pending), "Whatever", null, mode = MemoryContext.Mode.Full).message)
    }

    // The auto mode is all over it: the ones that might be used at the time of the update
    @Test fun autoGivesEveryProcedureWhenItFits() {
        val procs = (1..6).map { mem("$it", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(procs, "Whatever", null, mode = MemoryContext.Mode.Auto)
        assertEquals(procs.map { it.id }.toSet(), block.usedIds.toSet())
    }

    @Test fun fullKeepsProceduresCapped() {
        val procs = (1..6).map { mem("$it", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(procs, "Whatever", null, mode = MemoryContext.Mode.Full)
        assertEquals(MemoryContext.MAX_PROCEDURES, block.usedIds.size)
    }
}
