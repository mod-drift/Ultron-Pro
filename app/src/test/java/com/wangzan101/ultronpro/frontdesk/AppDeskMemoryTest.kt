package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.MemoryStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class AppDeskMemoryTest {
    private fun item(id: String, content: String, keywords: List<String> = emptyList()) =
        MemoryItem(id, MemoryKind.preference, content, keywords, MemorySource("manual", atMs = 1), MemoryStatus.active, createdAt = 1, updatedAt = 1)

    @Test fun recallsMatchingItems() = runBlocking {
        val memory = AppDeskMemory({ listOf(item("a", "Likes the window seat", listOf("Seats")), item("b", "I live in Shanghai")) })
        assertEquals("- Likes the window seat", memory.recall("Ordering tickets by window seat"))
    }

    @Test fun nothingFoundIsNull() = runBlocking {
        assertNull(AppDeskMemory({ listOf(item("a", "I live in Shanghai")) }).recall("Weather"))
    }

    @Test fun totalLengthIsCapped() = runBlocking {
        val items = (1..5).map { item("i$it", "Seating preference ${it}" + "Very".repeat(600), listOf("Seats")) }
        val text = AppDeskMemory({ items }).recall("Seats")!!
        assertTrue(text.length <= DESK_MEMORY_MAX_CHARS)
        assertTrue(text.isNotEmpty())
    }

    // The reading of memory is stuck in only this part, which cannot be held back.
    @Test fun hungLookupTimesOut() = runBlocking {
        val never = CountDownLatch(1)
        val memory = AppDeskMemory({ never.await(); emptyList() }, timeoutMs = 200)
        assertNull(memory.recall("Seats"))
    }
}
