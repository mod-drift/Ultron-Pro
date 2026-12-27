package com.wangzan101.ultronpro.core.learn.memory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One change; [undoToken] handed over to [MemoryStore.undo] can be reverted to before the change. */
sealed interface Change {
    val undoToken: String

    data class Added(val item: MemoryItem, override val undoToken: String) : Change
    data class Updated(val item: MemoryItem, val before: MemoryItem, override val undoToken: String) : Change
    data class Forgot(val before: MemoryItem, override val undoToken: String) : Change
}

/** Read and write the entire document; Crypto placement is implemented at the app layer. */
interface MemoryPersistence {
    fun load(): List<MemoryItem>
    fun save(items: List<MemoryItem>)
}

/** [code]:`sensitive` (Only automatic extraction without memory will encounter it)| `too_long`| `memory_full`| `not_found`| `duplicate_id`| `unavailable` (Memory file cannot be read for now). */
class MemoryRejected(val code: String) : Exception(code)

/**
 * The only entry point for writing memory. All write methods share a lock: serialization of writes to parallel tasks.
 * Before the user asks to record (automatic extraction), write [SensitiveFilter]; User-made notes and corrections ([[userAsked]) are stored as a basis—the user's request is the basis.
 * Change the entire order each time; Revoke tokens are only retained in memory for the most recent [UNDO_KEEP].
 */
class MemoryStore(
    private val persistence: MemoryPersistence,
    val clock: () -> Long,
    private val ids: () -> String,
    val limit: Int = 500,
    /**
     * When the user asks ULTRON-PRO to record something and the content contains a specific value the user hasn't mentioned: false (default) is not accepted; true is stored as is, and the source is recorded as `inferred`
     * (See [MemorySource]) Determined by the toggle in "Memory & Skills," read each time saved.
     */
    val inferenceAllowed: () -> Boolean = { false },
) {
    private val lock = Any()
    // If you cannot read (the keybank is temporarily unavailable), use it as an empty one, but do not write it: writing will overwrite the actual memory file with an empty table
    @Volatile private var loaded = false
    private val _items = MutableStateFlow(tryLoad() ?: emptyList())
    val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()

    /** Did you read the memory file this time? If false, write is always rejected (`unavailable`), [[reloadIfNeeded] and try again next time. */
    val available: Boolean get() = loaded

    /** If it hasn't been read before, read it again (call at the start of each task, before each write); Read returns true. */
    fun reloadIfNeeded(): Boolean = synchronized(lock) {
        if (loaded) return true
        val got = tryLoad() ?: return false
        _items.value = got
        true
    }

    // Approach (user personally requesting "to do this in the future") no longer waits for approval: previously saved pending approval is read in and treated as effective
    private fun tryLoad(): List<MemoryItem>? = try {
        persistence.load().map { if (it.status == MemoryStatus.pending) it.copy(status = MemoryStatus.active) else it }.also { loaded = true }
    } catch (e: Exception) {
        null
    }

    // The insertion order is the order of old and new; if exceeded, the oldest one is discarded
    private val undos = LinkedHashMap<String, Change>()

    fun add(kind: MemoryKind, content: String, keywords: List<String>, source: MemorySource, userAsked: Boolean = false): Result<Change.Added> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val text = clean(content)
        val kws = cleanKeywords(keywords)
        check(text, kws, source, userAsked)?.let { return Result.failure(it) }
        if (_items.value.size >= limit) return Result.failure(MemoryRejected("memory_full"))
        val now = clock()
        val id = ids()
        if (_items.value.any { it.id == id }) return Result.failure(MemoryRejected("duplicate_id"))
        val item = MemoryItem(
            id = id, kind = kind, content = text, keywords = kws, source = source,
            status = MemoryStatus.active,
            createdAt = now, updatedAt = now,
        )
        commit(_items.value + item)
        Result.success(remember { Change.Added(item, it) })
    }

    /**
     * [keywords]/[source] retains the original value when it is null; When you change the content, [MemoryItem.replaces] record the previous version. [userAsked] and [add].
     */
    fun update(id: String, content: String, keywords: List<String>?, source: MemorySource?, userAsked: Boolean = false): Result<Change.Updated> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val matches = _items.value.filter { it.id == id }
        if (matches.size > 1) return Result.failure(MemoryRejected("duplicate_id"))
        val before = matches.singleOrNull() ?: return Result.failure(MemoryRejected("not_found"))
        val text = clean(content)
        val kws = keywords?.let(::cleanKeywords) ?: before.keywords
        val src = source ?: before.source
        check(text, kws, src, userAsked)?.let { return Result.failure(it) }
        val item = before.copy(
            content = text, keywords = kws, source = src, updatedAt = clock(),
            // Still pending approval, replaces is still the same as the last approved version (new articles don't have it, null): 'Don't' only reverts to the approved content
            replaces = when {
                before.status == MemoryStatus.pending -> before.replaces
                text != before.content -> before.content
                else -> before.replaces
            },
        )
        commit(_items.value.map { if (it.id == id) item else it })
        Result.success(remember { Change.Updated(item, before, it) })
    }

    fun forget(id: String): Result<Change.Forgot> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val matches = _items.value.filter { it.id == id }
        if (matches.size > 1) return Result.failure(MemoryRejected("duplicate_id"))
        val before = matches.singleOrNull() ?: return Result.failure(MemoryRejected("not_found"))
        commit(_items.value.filter { it.id != id })
        Result.success(remember { Change.Forgot(before, it) })
    }

    /**
     * Token unknown, expired, or already used → false. Revert only if the article still looks like it after this revision (later edited/forgotten → false),
     * so as not to erase all subsequent changes; The same applies to newly added reverts; if an article has been modified after addition, it is not deleted as a whole. If a trade fails, throw the token, and the token can be retried while reserved.
     */
    fun undo(token: String): Boolean = synchronized(lock) {
        val change = undos[token] ?: return false
        val cur = _items.value
        val next = when (change) {
            is Change.Added -> {
                // If something is added and then changed (after approval, the model changes it to pending approval, or if the user changes content in settings), it won't be deleted: deleting will result in these changes
                // Erase the previously approved practices along with them; Only see fields identical to [Change.Updated].
                val now = cur.find { it.id == change.item.id }
                if (now != null && (now.content != change.item.content || now.keywords != change.item.keywords || now.source != change.item.source)) return false
                cur.filter { it.id != change.item.id }
            }
            is Change.Updated -> {
                // Just look at the fields changed this time; Subsequent usage counts and pinning are not considered "changed again" and are retained when restored
                val now = cur.find { it.id == change.item.id }
                if (now == null || now.content != change.item.content || now.keywords != change.item.keywords || now.source != change.item.source) return false
                val restored = change.before.copy(useCount = now.useCount, lastUsedAt = now.lastUsedAt, pinned = now.pinned)
                cur.map { if (it.id == restored.id) restored else it }
            }
            is Change.Forgot -> cur.filter { it.id != change.before.id } + change.before
        }
        commit(next)
        undos.remove(token)
        true
    }

    fun setPinned(id: String, pinned: Boolean): Unit = synchronized(lock) {
        if (!loaded) return
        val cur = _items.value
        if (cur.none { it.id == id }) return
        commit(cur.map { if (it.id == id) it.copy(pinned = pinned) else it })
    }

    fun markUsed(ids: List<String>): Unit = synchronized(lock) {
        if (ids.isEmpty() || !loaded) return
        val set = ids.toSet()
        val now = clock()
        commit(_items.value.map { if (it.id in set) it.copy(useCount = it.useCount + 1, lastUsedAt = now) else it })
    }

    /** Users want to clear everything: the original files that cannot be read are also overwritten with empty tables, which is exactly what the user wants. */
    fun clearAll(): Unit = synchronized(lock) {
        undos.clear()
        loaded = true
        commit(emptyList())
    }

    private fun check(content: String, keywords: List<String>, source: MemorySource, userAsked: Boolean): MemoryRejected? {
        if (content.isEmpty() || content.length > MAX_CONTENT) return MemoryRejected("too_long")
        if (userAsked) return null
        val texts = listOf(content) + keywords + listOfNotNull(source.quote)
        if (texts.any { SensitiveFilter.hit(it) != null }) return MemoryRejected("sensitive")
        return null
    }

    private fun cleanKeywords(keywords: List<String>) =
        keywords.map(::clean).filter { it.isNotEmpty() }.distinct().take(MAX_KEYWORDS)

    private fun commit(next: List<MemoryItem>) {
        // Catch: No writes can occur before the original file is read
        check(loaded) { "memory not loaded" }
        persistence.save(next)
        _items.value = next
    }

    private fun <C : Change> remember(make: (String) -> C): C {
        val change = make(ids())
        undos[change.undoToken] = change
        while (undos.size > UNDO_KEEP) undos.remove(undos.keys.first())
        return change
    }

    companion object {
        const val MAX_CONTENT = 200
        const val MAX_KEYWORDS = 8
        const val UNDO_KEEP = 50
        private val WHITESPACE = Regex("\\s+")

        // Line breaks and continuous spaces are compressed into a space: memory blocks are numbered by line, and the content must not contain line breaks
        private fun clean(content: String) = WHITESPACE.replace(content.trim(), " ")

        /** The number of characters in the input box is calculated as it was stored (after [clean]), so as not to match the actual storage capacity. */
        fun storedLength(content: String): Int = clean(content).length
    }
}
