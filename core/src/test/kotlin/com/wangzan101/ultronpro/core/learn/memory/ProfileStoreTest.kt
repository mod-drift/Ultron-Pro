package com.wangzan101.ultronpro.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileStoreTest {
    private class Backend : ProfileBackend {
        var rows = emptyList<ProfileEntry>()
        override fun read() = rows
        override fun write(entries: List<ProfileEntry>) { rows = entries }
    }

    @Test fun addReplaceDeleteAndFrozenSnapshot() {
        val db = Backend()
        var next = 0
        val store = ProfileStore(db, { 100L }, { (++next).toString() }, capacity = 2)
        assertTrue(store.add("Users like quiet hotels.") is ProfileChange.Applied)
        val frozen = store.snapshot()
        assertTrue(store.replace("Quiet!", "Transport facilities") is ProfileChange.Applied)
        assertEquals("Users like quiet hotels.", frozen.single().text)
        assertEquals("Users like a convenient hotel.", store.snapshot().single().text)
        assertEquals(ProfileStatus.superseded, db.rows.first().status)
        assertTrue(store.delete("Transport facilities") is ProfileChange.Applied)
        assertTrue(store.snapshot().isEmpty())
    }

    @Test fun fullAndAmbiguousNeverEvict() {
        val db = Backend()
        var next = 0
        val store = ProfileStore(db, { 1L }, { (++next).toString() }, capacity = 2)
        store.add("Users like light meals.")
        store.add("Users like light drinks.")
        val full = store.add("Users don't eat spicy.") as ProfileChange.Rejected
        assertEquals("profile_full", full.code)
        assertEquals(2, full.existing.size)
        assertEquals("match_not_unique", (store.replace("Light", "Salt") as ProfileChange.Rejected).code)
        assertEquals(2, store.snapshot().size)
    }
}
