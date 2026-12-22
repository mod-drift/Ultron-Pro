package com.wangzan101.ultronpro.memory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.wangzan101.ultronpro.core.learn.memory.MemoryStatus
import com.wangzan101.ultronpro.memory.MemoryRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sets the number of "memory" "skills" lines at the end of the first page: several (on you, preferences, practices) and several skills. */
data class MemorySummary(val memories: Int, val skills: Int)

/** Read once in the background when entering the page (and when [refresh] changes); it is null before reading. */
@Composable
fun rememberMemorySummary(runtime: MemoryRuntime, refresh: Any? = null): State<MemorySummary?> = produceState<MemorySummary?>(null, runtime, refresh) {
    value = withContext(Dispatchers.IO) { runCatching { runtime.summary() }.getOrNull() }
}

private fun MemoryRuntime.summary(): MemorySummary {
    val items = store().items.value
    return MemorySummary(
        memories = items.count { it.status == MemoryStatus.active },
        skills = skills().list().size,
    )
}
