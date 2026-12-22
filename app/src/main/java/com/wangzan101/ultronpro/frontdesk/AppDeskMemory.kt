package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.core.learn.memory.MemoryIndex
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.model.takeWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** The total number of relevant memories put into the foreground context can be up to this many words. */
const val DESK_MEMORY_MAX_CHARS = 1_500

/** Each sentence can fetch up to this many related memories. */
private const val DESK_MEMORY_ITEMS = 5

/** The maximum time to wait for a memory check is this long; when reading the memory file and getting stuck, only this paragraph will be missing, and the front desk will talk as usual. */
const val DESK_MEMORY_TIMEOUT_MS = 3_000L

/**
 * (a) The memory of each user in the front page: search by this sentence, one line, for a total length of not more than [DESK_MEMORY_MAX_CHARS];
 * It is null when it has not been retrieved or has not been read out after [timeoutMs]. Read only local memory, not connected to the Internet.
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
                // The first is to be placed in short-term for too long, and the rest is to be kept.
                if (out.isEmpty()) out.append(line.takeWhole(DESK_MEMORY_MAX_CHARS))
                break
            }
            out.append(next)
        }
        return out.toString().ifBlank { null }
    }
}
