package com.wangzan101.ultronpro.core.learn.memory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Read and write the entire copy; encrypted disk transfer is implemented by the app layer. */
interface TaskMemoryPersistence {
    fun load(): List<TaskMemory>
    fun save(items: List<TaskMemory>)
}

/**
 * The only write entry for cross-session task summaries. Same as [MemoryStore]: all writing methods share a lock, and writing of parallel tasks is serialized;
 * Read the disk to decrypt before writing. Do not write when it cannot be read (the keystore is temporarily unavailable), so as not to cover the real files with empty tables; discard the oldest files when the upper limit is exceeded.
 * This type of summary is a machine-written experience cache, without sensitive filtering, approval and revocation that only exist in memory.
 */
class TaskMemoryStore(
    private val persistence: TaskMemoryPersistence,
    val clock: () -> Long,
    private val ids: () -> String,
    val limit: Int = 200,
) {
    private val lock = Any()
    @Volatile private var loaded = false
    private val _items = MutableStateFlow(tryLoad() ?: emptyList())
    val items: StateFlow<List<TaskMemory>> = _items.asStateFlow()

    /** The file has been read this time; if false, writing will be rejected and try again next time. */
    val available: Boolean get() = loaded

    fun reloadIfNeeded(): Boolean = synchronized(lock) {
        if (loaded) return true
        val got = tryLoad() ?: return false
        _items.value = got
        true
    }

    private fun tryLoad(): List<TaskMemory>? = try {
        persistence.load().also { loaded = true }
    } catch (e: Exception) {
        null
    }

    /** Write a summary; if it cannot be read, the number is repeated, or the disk writing fails, false will be returned (the caller does not rely on its success). */
    fun add(task: TaskMemory): Boolean = synchronized(lock) {
        if (!reloadIfNeeded()) return false
        if (_items.value.any { it.id == task.id }) return false
        commit((_items.value + task).sortedBy { it.createdAt }.takeLast(limit))
        true
    }

    fun forget(id: String): Boolean = synchronized(lock) {
        if (!reloadIfNeeded()) return false
        if (_items.value.none { it.id == id }) return false
        commit(_items.value.filter { it.id != id })
        true
    }

    /** The user wants to clear all: the original files that cannot be read are also overwritten with empty tables. */
    fun clearAll(): Unit = synchronized(lock) {
        loaded = true
        commit(emptyList())
    }

    private fun commit(next: List<TaskMemory>) {
        check(loaded) { "task memory not loaded" }
        persistence.save(next)
        _items.value = next
    }
}
