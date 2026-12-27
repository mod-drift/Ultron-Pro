package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.core.learn.memory.MemoryIndex
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.model.takeWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** The most relevant memories placed in the front context are this many words in total. */
const val DESK_MEMORY_MAX_CHARS = 1_500

/** Each sentence can take at most as many related memories. */
private const val DESK_MEMORY_ITEMS = 5

/** Checking my memory would take at most this long; When the memory file gets stuck reading it, only this segment is missing; the front desk speaks as usual. */
const val DESK_MEMORY_TIMEOUT_MS = 3_000L

/**
 * Relevant memory of each user's original quote in the front end: search by sentence, line by line, total length not exceeding [DESK_MEMORY_MAX_CHARS];
 * If not retrieved or exceeds [timeoutMs] before it is read, it is null. Reads only local memory, no internet connection.
 */
class AppDeskMemory(
    private val items: () -> List<MemoryItem>,
    private val timeoutMs: Long = DESK_MEMORY_TIMEOUT_MS,
) {
    suspend fun recall(text: String): String? {
        return withTimeoutOrNull(timeoutMs) {
            runInterruptible(Dispatchers.IO) { render(MemoryIndex(items()).search(text, DESK_MEMORY_ITEMS).map { it.first }) }
        }
    }

    private fun render(found: List<MemoryItem>): String? {
        val out = StringBuilder()
        for (item in found) {
            val line = "- " + item.content
            val next = if (out.isEmpty()) line else "\n$line"
            if (out.length + next.length > DESK_MEMORY_MAX_CHARS) {
                // For the first one, just cut it short and put it in when it's super long; if you can't fit anything else, just skip it.
                if (out.isEmpty()) out.append(line.takeWhole(DESK_MEMORY_MAX_CHARS))
                break
            }
            out.append(next)
        }
        return out.toString().ifBlank { null }
    }
}
