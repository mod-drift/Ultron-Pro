package com.wangzan101.ultronpro.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoreTest {
    private class FakePersistence(var stored: List<MemoryItem> = emptyList()) : MemoryPersistence {
        var saves = 0
        var failNext = false
        override fun load() = stored
        override fun save(items: List<MemoryItem>) {
            if (failNext) { failNext = false; throw java.io.IOException("disk full") }
            saves++; stored = items
        }
    }

    private var now = 1_000L
    private var seq = 0
    private fun store(p: FakePersistence = FakePersistence(), limit: Int = 500) =
        MemoryStore(p, clock = { now }, ids = { "id${++seq}" }, limit = limit)

    private val said = MemorySource(type = "user_said", quote = "No cilantro for takeout", conversationId = "c1", atMs = 1L)

    private fun rejectCode(r: Result<*>) = (r.exceptionOrNull() as MemoryRejected).code

    /** All three categories are written down and used immediately; the methods do not wait for approval. Those previously saved for approval will be read in and processed as valid. */
    @Test fun everyKindIsActiveAndOldPendingLoadsActive() {
        val p = FakePersistence()
        val s = store(p)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.fact, "The user's mother wrote it as her mother", listOf("Mom"), said).getOrThrow().item.status)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.preference, "No cilantro for takeout", listOf("Out of the way"), said).getOrThrow().item.status)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.procedure, "We'll have to make a deal", listOf("Out of the way"), said).getOrThrow().item.status)
        p.stored = p.stored.map { if (it.kind == MemoryKind.procedure) it.copy(status = MemoryStatus.pending) else it }
        assertTrue(store(p).items.value.all { it.status == MemoryStatus.active })
    }

    @Test fun limitEnforced() {
        val s = store(limit = 2)
        s.add(MemoryKind.fact, "One", emptyList(), said).getOrThrow()
        s.add(MemoryKind.procedure, "Two", emptyList(), said).getOrThrow()
        assertEquals("memory_full", rejectCode(s.add(MemoryKind.fact, "III", emptyList(), said)))
        assertEquals(2, s.items.value.size)
    }

    @Test fun contentLengthEnforced() {
        val s = store()
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "   ", emptyList(), said)))
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "Word".repeat(201), emptyList(), said)))
        assertTrue(s.add(MemoryKind.fact, "Word".repeat(200), emptyList(), said).isSuccess)
        val id = s.items.value.single().id
        assertEquals("too_long", rejectCode(s.update(id, "Word".repeat(201), null, null)))
    }

    @Test fun sensitiveRejected() {
        val s = store()
        assertEquals("sensitive", rejectCode(s.add(MemoryKind.fact, "The payment code is 123456", emptyList(), said)))
        assertEquals("sensitive", rejectCode(s.add(MemoryKind.fact, "Users like light", listOf("Authentication code 8842"), said)))
        assertTrue(s.items.value.isEmpty())
        // The user's mind is clear
        assertTrue(s.add(MemoryKind.fact, "User 's wifi password is abc12345", emptyList(), said, userAsked = true).isSuccess)
    }

    @Test fun updateKeepsBeforeAndUndoRestores() {
        val s = store()
        val added = s.add(MemoryKind.preference, "No cilantro for takeout", listOf("Out of the way"), said).getOrThrow()
        now = 2_000L
        val upd = s.update(added.item.id, "No cilantro and onions for takeout", null, null).getOrThrow()
        assertEquals(added.item, upd.before)
        assertEquals("No cilantro and onions for takeout", upd.item.content)
        assertEquals("No cilantro for takeout", upd.item.replaces)
        assertEquals(listOf("Out of the way"), upd.item.keywords)
        assertEquals(2_000L, upd.item.updatedAt)
        assertTrue(s.undo(upd.undoToken))
        assertEquals(listOf(added.item), s.items.value)
        assertFalse(s.undo(upd.undoToken)) // The token is expired once it has been used
        assertEquals("not_found", rejectCode(s.update("nope", "x", null, null)))
    }

    @Test fun forgetThenUndoRestores() {
        val s = store()
        val added = s.add(MemoryKind.fact, "User lives in Pudong", emptyList(), said).getOrThrow()
        val f = s.forget(added.item.id).getOrThrow()
        assertEquals(added.item, f.before)
        assertTrue(s.items.value.isEmpty())
        assertTrue(s.undo(f.undoToken))
        assertEquals(listOf(added.item), s.items.value)
        assertEquals("not_found", rejectCode(s.forget("nope")))
    }

    @Test fun addThenUndoRemoves() {
        val s = store()
        val added = s.add(MemoryKind.fact, "User lives in Pudong", emptyList(), said).getOrThrow()
        assertTrue(s.undo(added.undoToken))
        assertTrue(s.items.value.isEmpty())
        assertFalse(s.undo("unknown"))
    }

    @Test fun undoTokensKeepOnlyLatest50() {
        val s = store()
        val tokens = (1..51).map { s.add(MemoryKind.fact, "Fact $it", emptyList(), said).getOrThrow().undoToken }
        assertFalse(s.undo(tokens.first()))
        assertTrue(s.undo(tokens.last()))
    }

    /** The changed method (even if it is automatically extracted by the model) will still take effect and will not return to pending approval. */
    @Test fun updatedProcedureStaysActive() {
        val s = store()
        val added = s.add(MemoryKind.procedure, "We'll have to make a deal", emptyList(), said).getOrThrow()
        val auto = MemorySource(type = "auto", quote = "Check the coupons at the takeout", conversationId = "c1", atMs = 2L)
        val updated = s.update(added.item.id, "We'll have to make a deal", listOf("coupons"), auto).getOrThrow()
        assertEquals(MemoryStatus.active, updated.item.status)
        assertNull(updated.item.replaces)
        assertEquals(listOf("coupons"), updated.item.keywords)
    }

    @Test fun markUsedCountsAndTimestamps() {
        val s = store()
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow().item
        val b = s.add(MemoryKind.fact, "B", emptyList(), said).getOrThrow().item
        now = 5_000L
        s.markUsed(listOf(a.id))
        s.markUsed(listOf(a.id))
        val byId = s.items.value.associateBy { it.id }
        assertEquals(2, byId.getValue(a.id).useCount)
        assertEquals(5_000L, byId.getValue(a.id).lastUsedAt)
        assertEquals(0, byId.getValue(b.id).useCount)
        assertNull(byId.getValue(b.id).lastUsedAt)
    }

    @Test fun everyChangePersists() {
        val p = FakePersistence()
        val s = store(p)
        val a = s.add(MemoryKind.procedure, "Approach", emptyList(), said).getOrThrow()
        assertEquals(1, p.saves)
        s.update(a.item.id, "New approaches", listOf("k"), null).getOrThrow(); assertEquals(2, p.saves)
        s.setPinned(a.item.id, true); assertEquals(3, p.saves)
        s.markUsed(listOf(a.item.id)); assertEquals(4, p.saves)
        val f = s.forget(a.item.id).getOrThrow(); assertEquals(5, p.saves)
        s.undo(f.undoToken); assertEquals(6, p.saves)
        s.clearAll(); assertEquals(7, p.saves)
        assertEquals(s.items.value, p.stored)
        // The rejected write-in-the-trip
        s.add(MemoryKind.fact, "", emptyList(), said)
        assertEquals(7, p.saves)
        // Read back from the dropboard when restarting
        val p2 = FakePersistence()
        val s1 = store(p2)
        s1.add(MemoryKind.fact, "Ace", emptyList(), said)
        assertEquals(p2.stored, store(p2).items.value)
    }

    @Test fun clearAllEmpties() {
        val s = store()
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow()
        s.clearAll()
        assertTrue(s.items.value.isEmpty())
        assertFalse(s.undo(a.undoToken)) // We can't undo it after we've cleared it
    }

    @Test fun updateUndoRefusedAfterLaterChange() {
        val s = store()
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow()
        val first = s.update(a.item.id, "B", null, null).getOrThrow()
        val second = s.update(a.item.id, "c", null, null).getOrThrow()
        assertFalse(s.undo(first.undoToken)) // Then I changed it. I can't erase the "C"
        assertEquals("c", s.items.value.single().content)
        assertTrue(s.undo(second.undoToken))
        assertEquals("B", s.items.value.single().content)
        val third = s.update(a.item.id, "Ding", null, null).getOrThrow()
        s.forget(a.item.id).getOrThrow()
        assertFalse(s.undo(third.undoToken)) // The things that have been forgotten will not be removed from the newer
        assertTrue(s.items.value.isEmpty())
    }

    /** After being added and then modified: the undo of the new addition cannot erase the entire subsequent changes (the same rule as the undo of the modification). */
    @Test fun addUndoRefusedAfterLaterChange() {
        val s = store()
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow()
        s.update(a.item.id, "B", null, null).getOrThrow()
        assertFalse(s.undo(a.undoToken)) // And then I changed it
        assertEquals("B", s.items.value.single().content)
    }

    @Test fun updateUndoKeepsUsageAndPin() {
        val s = store()
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow()
        val upd = s.update(a.item.id, "B", null, null).getOrThrow()
        now = 9_000L
        s.markUsed(listOf(a.item.id))
        s.setPinned(a.item.id, true)
        assertTrue(s.undo(upd.undoToken)) // It's been used, tops aren't changed
        val cur = s.items.value.single()
        assertEquals("Ace", cur.content)
        assertEquals(1, cur.useCount)
        assertEquals(9_000L, cur.lastUsedAt)
        assertTrue(cur.pinned)
    }

    @Test fun unreadableFileNeverOverwrittenAndRetried() {
        var failures = 2
        val p = object : MemoryPersistence {
            var stored = listOf(MemoryItem("old", MemoryKind.fact, "The old memories", emptyList(), said, MemoryStatus.active, createdAt = 0, updatedAt = 0))
            var saves = 0
            override fun load(): List<MemoryItem> { if (failures-- > 0) throw java.security.KeyStoreException("busy"); return stored }
            override fun save(items: List<MemoryItem>) { saves++; stored = items }
        }
        val s = MemoryStore(p, clock = { now }, ids = { "id${++seq}" })
        assertFalse(s.available)
        assertTrue(s.items.value.isEmpty())
        assertEquals("unavailable", rejectCode(s.add(MemoryKind.fact, "New", emptyList(), said))) // And the second reading failed
        assertEquals(0, p.saves)
        s.markUsed(listOf("old"))
        assertEquals(0, p.saves)
        // Third reading: The original is still there, the new one is added to the last
        assertTrue(s.add(MemoryKind.fact, "New", emptyList(), said).isSuccess)
        assertTrue(s.available)
        assertEquals(listOf("The old memories", "New"), p.stored.map { it.content })
    }

    @Test fun contentWhitespaceCollapsed() {
        val s = store()
        val a = s.add(MemoryKind.fact, "  User lives in \n Pun, Zhang Jiang ", listOf(" Address "), said).getOrThrow()
        assertEquals("User lives in Putudong, Zhang Jiang", a.item.content)
        assertEquals(listOf("Address"), a.item.keywords)
        assertEquals("User lives in Zhang Jiang", s.update(a.item.id, "User lives in \t\t Zhang Jiang", null, null).getOrThrow().item.content)
    }

    /** The number of words displayed in the input box is counted as it is saved: extra blank spaces do not count, and it is determined by whether it can be saved. */
    @Test fun storedLengthCountsWhatGetsSaved() {
        assertEquals(0, MemoryStore.storedLength("   "))
        // Line change and consecutive blanks to a space, with no counting of the opening blanks
        assertEquals(10, MemoryStore.storedLength("  User lives in \n Pun, Zhang Jiang "))
        // 200 characters plus extra blanks at the beginning and end: display 200, can be saved
        assertEquals(200, MemoryStore.storedLength("  " + "Word".repeat(200) + "  \n"))
        // True 201: Show 201, can't save it
        assertEquals(201, MemoryStore.storedLength("Word".repeat(201)))
        val s = store()
        assertTrue(s.add(MemoryKind.fact, "  " + "Word".repeat(200) + "  \n", emptyList(), said).isSuccess)
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "Word".repeat(201), emptyList(), said)))
    }

    @Test fun replacesNotSetWhenContentUnchanged() {
        val s = store()
        val a = s.add(MemoryKind.fact, "User lives in Pudong", emptyList(), said).getOrThrow()
        assertNull(s.update(a.item.id, "User lives in Pudong", listOf("Address"), null).getOrThrow().item.replaces)
        val moved = s.update(a.item.id, "User lives in Zhang Jiang", null, null).getOrThrow().item
        assertEquals("User lives in Pudong", moved.replaces)
        assertEquals("User lives in Pudong", s.update(a.item.id, "User lives in Zhang Jiang", listOf("Home"), null).getOrThrow().item.replaces)
    }

    @Test fun undoTokenKeptWhenPersistFails() {
        val p = FakePersistence()
        val s = store(p)
        val a = s.add(MemoryKind.fact, "Ace", emptyList(), said).getOrThrow()
        p.failNext = true
        assertTrue(runCatching { s.undo(a.undoToken) }.isFailure)
        assertEquals(1, s.items.value.size)
        assertTrue(s.undo(a.undoToken))
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun duplicateIdsNeverAddUpdateOrDelete() {
        val first = MemoryItem("same", MemoryKind.fact, "Ace", emptyList(), said, MemoryStatus.active, createdAt = 0, updatedAt = 0)
        val second = first.copy(content = "B")
        val p = FakePersistence(listOf(first, second))
        val s = MemoryStore(p, clock = { now }, ids = { "same" })
        assertEquals("duplicate_id", rejectCode(s.add(MemoryKind.fact, "c", emptyList(), said)))
        assertEquals("duplicate_id", rejectCode(s.update("same", "I've changed", null, said)))
        assertEquals("duplicate_id", rejectCode(s.forget("same")))
        assertEquals(listOf("Ace", "B"), s.items.value.map { it.content })
        assertEquals(0, p.saves)
    }
}
