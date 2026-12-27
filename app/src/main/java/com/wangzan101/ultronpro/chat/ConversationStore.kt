package com.wangzan101.ultronpro.chat

import android.content.Context
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.NoticeTurn
import com.wangzan101.ultronpro.core.run.record.RunMetricsStore
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import com.wangzan101.ultronpro.core.model.usage.ConversationUsage
import com.wangzan101.ultronpro.core.remote.RemoteTaskService
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.PersonaStore
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.core.learn.memory.MemoryNote
import com.wangzan101.ultronpro.core.learn.memory.NoteKind
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** A small JSON file for each conversation is placed in the App's private directory; it will still be there after restarting. */
class ConversationStore private constructor(
    private val dir: File,
    private val clock: () -> Long,
    private val readConversation: (File) -> String,
    private val keptFiles: KeptFiles.History?,
) {
    constructor(dir: File, clock: () -> Long = System::currentTimeMillis, readConversation: (File) -> String = { it.readText() }) :
        this(dir, clock, readConversation, null)

    internal constructor(dir: File, keptFiles: KeptFiles.History) : this(dir, System::currentTimeMillis, { it.readText() }, keptFiles)

    constructor(context: Context) : this(File(context.filesDir, "conversations"), KeptFiles.history(context))

    fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    private val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    private val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    private fun usageFile(id: String) = File(dir, "${file(id).name}.usage")

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage {
        val saved = usageFile(id)
        if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
        val branch = branchOrigin(id)
        val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
        val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
        if (history.isEmpty()) return ConversationUsage()
        val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
        // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
        return ConversationUsage(input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
            output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens }, partial = true)
    }

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdate(id, change)
        // The subtasks dispatched by the frontend run in the hidden subsession, and the usage and the latest main model request are synchronously recorded back to the corresponding frontend session.
        availableDeskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
            if (applyUsageUpdate(parent, change)) changed = true
        }
        if (changed) usageRevision.value++
    }

    private fun applyUsageUpdate(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
        if (safe(id) in deleted) return false
        val old = usageSnapshot(id)
        val next = change(old)
        if (old == next) return false
        dir.mkdirs()
        AtomicFiles.write(usageFile(id), usageJson.encodeToString(ConversationUsage.serializer(), next), durable = false)
        return true
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Written dialogue numbers: sent once when saving a round, changing a certain round, and removing memory prompts, no matter who wrote it (dialogue page, suspension capsule, timed task).
     * The conversation page and sidebar are reread accordingly, and what's on the screen is the saved copy.
     */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Deleted conversation number: sent once every [delete] ([changes] is also sent). The suspension capsule accordingly removes the task that just ended the conversation, and the card no longer continues it. */
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    /**
     * Which conversation the user is currently in, see [CurrentChat]. There is a `current` file in the conversation directory (not `.json`, do not enter [list]);
     * After the process is restarted, it can still be read back. The capsule does not have to wait for the session file to be written down to know which one is newly opened.
     */
    private val _current = MutableStateFlow(readCurrent())

    val current: StateFlow<CurrentChat?> = _current.asStateFlow()

    fun currentChat(): CurrentChat? = _current.value

    /** Remember which conversation the user is in at the moment; deleted conversations cannot be remembered. Once written in, send [current]. */
    @Synchronized
    fun setCurrent(chat: CurrentChat?) {
        val target = when (chat) {
            is CurrentChat.Open -> if (safe(chat.id) in deleted) null else CurrentChat.Open(shownConversation(chat.id))
            else -> chat
        }
        if (target == _current.value) return
        dir.mkdirs()
        runCatching {
            when (target) {
                null -> currentFile().delete()
                CurrentChat.Fresh -> currentFile().writeText(CURRENT_FRESH)
                is CurrentChat.Open -> currentFile().writeText(safe(target.id))
            }
        }
        _current.value = target
    }

    private fun readCurrent(): CurrentChat? {
        val f = currentFile().takeIf { it.isFile } ?: return null
        val text = runCatching { f.readText().trim() }.getOrNull().orEmpty()
        return when {
            text.isEmpty() -> null
            text == CURRENT_FRESH -> CurrentChat.Fresh
            // In the past, it was possible to record the sub-conversation as the current conversation: switch it back to the chat it belongs to when starting
            // (At this time, the other fields have not been initialized, just check whether the file in the foreground dialogue is still there)
            else -> safe(text).takeIf(String::isNotEmpty)?.let { id ->
                CurrentChat.Open(deskParent(id)?.takeIf { file(it).isFile } ?: id)
            }
        }
    }

    /**
     * Dialogue list, the most recently modified one is first; [ConversationSummary.title] is the title (modified or created by the user), if not, it is the first sentence;
     * [ConversationSummary.pinnedAt] is the top time; [ConversationSummary.page] is the page from which it started;
     * [ConversationSummary.branchOf] is the round from which conversation it was separated from; [ConversationSummary.archivedAt] is the archive time;
     * [ConversationSummary.restoredAt] is the most recent time when archiving was manually canceled (automatic archiving will give a grace period based on this).
     * Conversations without content are not listed; archived conversations are not listed by default, see [includeArchived].
     */
    fun list(includeArchived: Boolean = false): List<ConversationSummary> =
        listPage(0, Int.MAX_VALUE, includeArchived = includeArchived)

    /**
     * Text index for sidebar search: The title is passed in by the caller along with [ConversationSummary], and the text is cached according to the modification time of the conversation file.
     * Reading files does not occupy the lock of this class and does not block the rewriting of the final task.
     */
    val search: ConversationSearch = ConversationSearch(::file) { read(it)?.map { record -> record.first } }

    /** Active conversations that have not yet saved their first round are listed first and share a set of tabs with conversations on disk. Archived conversations are not listed by default. */
    fun listPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationSummary> = emptyList(),
        includeArchived: Boolean = false,
    ): List<ConversationSummary> {
        ensureIndex()
        synchronized(this) {
            val idx = metas!!
            val unsaved = pending.asSequence()
                .filter { p -> idx[safe(p.id)]?.let { withBody(safe(p.id), it) }?.first == null }
                .filter { includeArchived || idx[safe(it.id)]?.archivedAt == null }
                .filterNot { hiddenIn(idx, it.id) }
            val saved = idx.entries.filter { it.value.saved }.map { it.key to it.value }
                .sortedWith(compareByDescending<Pair<String, Meta>> { it.second.updatedAt }.thenBy { "${it.first}.json" })
                .asSequence().mapNotNull { (id, stat) ->
                    // The main text summary (first sentence) is only read when reaching this item, and the reading is recorded in the table; cold start turns to the first page and only reads this page
                    val m = withBody(id, stat)
                    if (m.first == null) return@mapNotNull null
                    // The sub-dialogues activated by the front desk can be seen in the front desk dialogue. If the front desk dialogue is gone, it will be listed separately.
                    if (hiddenIn(idx, id)) return@mapNotNull null
                    if (!includeArchived && m.archivedAt != null) return@mapNotNull null
                    ConversationSummary(id, m.title ?: m.first!!, m.updatedAt, m.pinnedAt, m.page, m.branch, m.archivedAt, m.restoredAt, m.projectId,
                        via = m.firstVia)
                }
            return (unsaved + saved).drop(offset).take(limit).toList()
        }
    }

    /** Read-only console uses: recent conversations (excluding archives), returned together with the round number. */
    fun listForConsole(limit: Int): List<ConversationSummary> {
        val page = listPage(0, limit)
        return synchronized(this) { page.map { s -> s.copy(turnCount = metas?.get(s.id)?.let { withBody(s.id, it) }?.turnCount ?: 0) } }
    }

    /**
     * Everything a conversation needs in lists, items, subconversations, model references, memory cleanup (an entry in the in-process summary table).
     * When you use it for the first time, scan the entire directory ([ensureIndex]), and then update it in place every time you write it ([touch]). The list only reads this table, and no longer lists the directory and reads side files every time.
     */
    private data class Meta(
        val saved: Boolean = false,
        /** The following three items (first sentence, round number, quoted memory) are only available after reading the text; when loading the table, only the file time is read, and the text is not read. */
        val bodyKnown: Boolean = false,
        val first: String? = null,
        val turnCount: Int = 0,
        val updatedAt: Long = 0L,
        val memoryIds: Set<String> = emptySet(),
        val title: String? = null,
        val pinnedAt: Long? = null,
        val page: PageOrigin? = null,
        val branch: BranchOrigin? = null,
        val archivedAt: Long? = null,
        val restoredAt: Long? = null,
        val projectId: String? = null,
        val deskParent: String? = null,
        val mainConfigId: String? = null,
        /** Which AI said the first sentence ([Turn.via]); only after reading the text. */
        val firstVia: String? = null,
    )

    /** Summary table; null means it has not been loaded yet. Only read and write within locks of this class. */
    private var metas: MutableMap<String, Meta>? = null
    /** Summary table of conversations written during loading (out-of-lock scan); reread these within the lock after scanning, and the writes during the scan will not be lost. */
    private var touchedWhileLoading: MutableSet<String>? = null

    private fun Meta.withRecords(records: List<Pair<Turn, List<SharedFile>>>?, modified: Long) = copy(
        saved = true, bodyKnown = true, first = records?.firstOrNull()?.first?.userText, firstVia = records?.firstOrNull()?.first?.via,
        turnCount = records?.size ?: 0, updatedAt = modified,
        memoryIds = records.orEmpty().flatMapTo(mutableSetOf()) { (t, _) -> t.memoryNotes.map { it.memoryId } + t.usedMemory },
    )

    private fun mainConfigId(id: String) = (settings(id).main as? ModelChoice.Model)?.configId

    /**
     * Supplement the text summary (must be called within the lock): If you have not read it, read it once and record it in the table. By the way, note the last message time. There is no need to read it again for automatic archiving.
     * If an error occurs while reading the file, it will be thrown as it is and will not be recorded in the table. It will be read again next time.
     */
    private fun withBody(id: String, m: Meta): Meta {
        if (m.bodyKnown || !m.saved) return m
        val f = file(id)
        val modified = f.lastModified()
        val size = f.length()
        val records = read(f)
        records?.takeIf { it.isNotEmpty() }?.maxOf { it.first.atMs ?: modified }?.let { time ->
            messageTimes[f.name] = MessageTime(modified, size, time)
        }
        return m.withRecords(records, modified).also { next -> metas?.let { if (it.containsKey(id)) it[id] = next } }
    }

    /** Reads a session's side files and file time from disk; does not read the text (see [withBody]). */
    private fun readMeta(id: String): Meta {
        val f = file(id)
        val base = if (f.isFile) Meta(saved = true, updatedAt = f.lastModified()) else Meta()
        return base.copy(
            title = title(id), pinnedAt = pinnedAt(id), page = pageOrigin(id), branch = branchOrigin(id),
            archivedAt = archivedAt(id), restoredAt = restoredAt(id), projectId = projectId(id),
            deskParent = deskParent(id), mainConfigId = mainConfigId(id),
        )
    }

    /** When used for the first time, scan the entire directory outside the lock; it cannot be called while the lock is held (otherwise the scan blocks writing). */
    private fun ensureIndex() {
        synchronized(this) {
            if (metas != null) return
            if (touchedWhileLoading == null) touchedWhileLoading = mutableSetOf()
        }
        val ids = dir.list().orEmpty().mapNotNullTo(sortedSetOf()) { n -> n.substringBefore('.', "").takeIf(String::isNotEmpty) }
        val built = mutableMapOf<String, Meta>()
        ids.forEach { id -> readMeta(id).takeIf { it != Meta() }?.let { built[id] = it } }
        synchronized(this) {
            if (metas != null) return
            touchedWhileLoading.orEmpty().forEach { id ->
                val m = if (id in deleted) Meta() else readMeta(id)
                if (m == Meta()) built.remove(id) else built[id] = m
            }
            touchedWhileLoading = null
            metas = built
        }
    }

    /** After writing, update this item in the summary table in place (must be called within the lock); write it down before the table is loaded, and reread it after loading. */
    private fun touch(id: String, change: (Meta) -> Meta) {
        val key = safe(id)
        touchedWhileLoading?.add(key)
        val map = metas ?: return
        val next = change(map[key] ?: Meta())
        if (next == Meta()) map.remove(key) else map[key] = next
    }

    /** Summary table version of [availableDeskParent], for lists. */
    private fun hiddenIn(idx: Map<String, Meta>, id: String): Boolean {
        val parent = idx[safe(id)]?.deskParent ?: return false
        return isDeskParentAvailable(parent) { idx[parent]?.saved == true }
    }

    /** A good title for the conversation (see [ConversationTitler]); if not, it is null if it cannot be read. The title is placed in the `.title` file next to the conversation file, leaving the format of the conversation file unchanged. */
    @Synchronized
    fun title(conversationId: String): String? =
        runCatching { titleFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    /**
     * Deleted conversations. The "rewrite" that comes after deletion (the title created in the background, the ending and explanation after the task is completed) will no longer be written back;
     * Add another round of deposit ([append]) to start using this number again and remove it from here. Only recorded in the process;
     * The writeback of task running with generation needs to pass the runEpoch level of [append], and the expired one will not be counted as a restart.
     */
    private val deleted = mutableSetOf<String>()
    // Only used within this process and this lock to prevent conversations written after filtering from being archived by old snapshots.
    private val archiveVersions = mutableMapOf<String, Long>()
    private data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    private val messageTimes = mutableMapOf<String, MessageTime>()
    private fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    /**
     * The persistent generation of this conversation: increases by one every time it is deleted, and can still be read after the process is restarted.
     * When a task is created/enqueued, the current generation is recorded and saved with the running ledger, and is brought with it when finishing and restoring the writeback (see runEpoch of [append]);
     * What's wrong is that the conversation was deleted after that, and this time it was written back as invalid. Never deleted (no generation files) is 0.
     */
    @Synchronized
    fun epoch(conversationId: String): Long = readEpoch(conversationId)

    private fun epochFile(id: String) = File(dir, "${safe(id)}.epoch")

    private fun readEpoch(conversationId: String): Long =
        runCatching { epochFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull() ?: 0L

    /** Place the generation on the disk (place it before changing the name, and half of it will not be left even if the power is off); if it cannot be placed, it returns false, and the caller cannot continue to delete the history. */
    private fun writeEpoch(conversationId: String, value: Long): Boolean {
        dir.mkdirs()
        return runCatching {
            AtomicFiles.write(epochFile(conversationId), value.toString(), durable = true, move = AtomicFiles.Move.Atomic)
        }.getOrDefault(false)
    }

    /**
     * Delete everything that's left of a conversation: conversation files, titles, pins, page sources, branch sources, as well as half-written temporary files and damaged files that have been moved aside.
     * Before deleting, the generation is permanently increased by one (the same lock is used for writing): the old task is subsequently ended or the round of rewriting is resumed, and is discarded due to expiration of the generation, and the conversation will not be written back.
     * If the generation cannot be written in, it will not be deleted. There will be no "History was deleted, but the generation is still old." The generation file itself is not within the scope of deletion and will still be retained after deletion.
     * After deletion, clean up private files that have no historical references and issue [changes] and [deletions].
     * The dialog workspace, scheduled tasks, and running tasks are not managed here, see [ConversationDeleter].
     */
    @Synchronized
    fun delete(conversationId: String) {
        // Advance the generation first and then delete the file (in the same lock): when the file is deleted halfway and fails, the main file is still there (it was deleted last);
        // In the reverse order, the history may be gone, the generation is still the same, and the dialogue can be written back by rewriting the old tasks.
        if (!writeEpoch(conversationId, readEpoch(conversationId) + 1)) {
            throw IOException("Cannot persist conversation epoch")
        }
        bumpArchiveVersion(conversationId)
        val removedFiles = if (keptFiles == null) emptyList() else {
            runCatching { records(conversationId).flatMap { it.second } }.getOrDefault(emptyList())
        }
        val main = file(conversationId).name
        val metadata = setOf(titleFile(conversationId).name, pinFile(conversationId).name,
            pageFile(conversationId).name, branchFile(conversationId).name, branchFile(conversationId).name + ".tmp", archiveFile(conversationId).name,
            restoreFile(conversationId).name, personaFile(conversationId).name, personaFile(conversationId).name + ".tmp",
            projectFile(conversationId).name, projectFile(conversationId).name + ".tmp", deskParentFile(conversationId).name,
            settingsFile(conversationId).name, settingsFile(conversationId).name + ".tmp")
        val files = dir.listFiles { f -> f.name == main || f.name.startsWith("$main.") || f.name in metadata }
            ?: if (Files.notExists(dir.toPath())) emptyArray() else throw IOException("Cannot list conversation files")
        // Leave the history in place if any of its companion files cannot be removed.
        files.sortedBy { it.name == main }.forEach { file ->
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Unexpected conversation directory: ${file.name}")
            Files.deleteIfExists(path)
        }
        cleanKeptFiles(conversationId, removedFiles, deleting = true)
        usageRevision.value++
        deleted += safe(conversationId)
        liveDeskParents.remove(safe(conversationId))
        pendingSettings.remove(safe(conversationId))
        messageTimes.remove(main)
        touchedWhileLoading?.add(safe(conversationId))
        metas?.remove(safe(conversationId))
        // What is deleted is exactly what the user is currently looking at: no longer pointing at it, the capsule falls back to the most recent one
        if (_current.value == CurrentChat.Open(safe(conversationId))) setCurrent(null)
        _changes.tryEmit(conversationId)
        _deletions.tryEmit(conversationId)
    }

    /** Write the history first, then check the remaining references in the same lock; keep candidate files if there are conversations that cannot be read. */
    private fun cleanKeptFiles(conversationId: String, removed: List<SharedFile>, deleting: Boolean = false) {
        val kept = keptFiles ?: return
        runCatching {
            val candidates = removed.mapNotNullTo(mutableSetOf()) {
                kept.file(it.uri)?.takeIf { file -> deleting || !kept.isOwnedBy(file, conversationId) }
            }
            if (deleting) candidates += kept.owned(conversationId)
            // Remote receipts are cleared only when the original conversation is deleted; editing and resending the truncated rounds will not affect computer downloads.
            candidates.removeAll { candidate ->
                val owner = kept.ownerId(candidate)
                RemoteTaskService.isConversation(owner) && !Files.notExists(file(owner).toPath(), LinkOption.NOFOLLOW_LINKS)
            }
            if (candidates.isEmpty()) return
            val remaining = allRecords()
            if (remaining.hasReadFailures) return
            for ((_, records) in remaining.conversations) {
                for ((_, files) in records) {
                    files.forEach { kept.file(it.uri)?.let(candidates::remove) }
                }
                if (candidates.isEmpty()) return
            }
            candidates.forEach { kept.delete(it) }
        }
    }

    /**
     * Write down a good title for the conversation (name given by the model or when dispatching the order); if there is already a title (given by the user or changed by the user), leave it unchanged (the title is only given once). Returns true if written.
     * Therefore, when the background title is late, the name that the user changed first will not be blocked. Mark a `.title_auto` next to it, separate from the name changed by the user ([titleByModel]).
     */
    @Synchronized
    fun setTitle(conversationId: String, title: String): Boolean {
        if (title(conversationId) != null) return false
        val ok = writeTitle(conversationId, title)
        if (ok) runCatching { autoTitleFile(conversationId).writeText("") }
        return ok
    }

    /** The user renames the conversation: regardless of whether there is a title, it is replaced with [title]; if it is empty, it is not changed. Returns true if written. Once modified, it will no longer be counted as a model. */
    @Synchronized
    fun rename(conversationId: String, title: String): Boolean {
        val ok = writeTitle(conversationId, title)
        if (ok) autoTitleFile(conversationId).delete()
        return ok
    }

    /** This title is given by the model (or given when dispatching an order) and is not changed by the user. The old titles I saved before I split the memory are neither. */
    @Synchronized
    fun titleByModel(conversationId: String): Boolean = autoTitleFile(conversationId).isFile

    private fun writeTitle(conversationId: String, title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = runCatching { titleFile(conversationId).writeText(t) }.isSuccess
        touch(conversationId) { it.copy(title = title(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** The time when the conversation is pinned to the top; if it is not pinned or cannot be read, it is null. Place it in the `.pin` file next to the conversation file. */
    @Synchronized
    fun pinnedAt(conversationId: String): Long? =
        runCatching { pinFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Pin it to the top ([pinned] is true, note the time [at]) or cancel the pin. Deleted conversations remain unchanged. Changed to return true. */
    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = pinFile(conversationId)
        val ok = if (pinned) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else !f.exists() || f.delete()
        touch(conversationId) { it.copy(pinnedAt = pinnedAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** The time when the conversation was archived; if it is not archived or cannot be read, it is null. Place it in the `.archive` file next to the conversation file. */
    @Synchronized
    fun archivedAt(conversationId: String): Long? =
        runCatching { archiveFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /**
     * The last time the archive was manually canceled; if it has not been canceled or cannot be read, it is null. Put it in the `.restored` file.
     * Automatic archiving accordingly gives a grace period to manually restored conversations, so that they will not be taken away again as soon as they are restored.
     */
    @Synchronized
    fun restoredAt(conversationId: String): Long? =
        runCatching { restoreFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Archive ([archived] is true, note the time [at]) or cancel archiving. Also note the recovery time when canceling archiving, see [restoredAt]. Deleted conversations remain unchanged. Changed to return true. */
    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = archiveFile(conversationId)
        val ok = if (archived) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else {
            val removed = !f.exists() || f.delete()
            // Remember the time for manual recovery separately
            if (removed && dir.isDirectory) runCatching { restoreFile(conversationId).writeText(at.toString()) }
            removed
        }
        touch(conversationId) { it.copy(archivedAt = archivedAt(conversationId), restoredAt = restoredAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** Old records with missing message times use the file time; background overwriting should not change the last message time of records with time. */
    private fun lastMessageAt(f: File): Long? {
        val records = read(f)?.takeIf { it.isNotEmpty() } ?: return null
        return records.maxOf { it.first.atMs ?: f.lastModified() }
    }

    /**
     * Which page does the conversation start from (the user asks ULTRON-PRO for the page on the browser page); if not, it is null if it cannot be read.
     * Place it in the `.page` file next to the conversation file (JSON: url, host, title), and the format of the conversation file will not change; old conversations do not have this file.
     */
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = runCatching {
        val f = pageFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    /** Note which page the conversation begins on (then change to the latest page when continuing on the same page). Deleted conversations remain unchanged. Returns true if written. */
    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        val ok = runCatching { pageFile(conversationId).writeText(json.toString()) }.isSuccess
        touch(conversationId) { it.copy(page = pageOrigin(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * The personality used for this dialogue; if it does not exist, cannot be read, or the id is invalid, it will be null. Put it in `<id>.persona` (JSON: version, current, history).
     * After the personality is deleted, the side files are still there: the caller takes [PersonaBinding.personaId] and cannot find it in PersonaStore, so it is treated as missing.
     */
    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = runCatching {
        val f = personaFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    /**
     * Replace the personality used for this conversation; null means return to the default (delete the side file). Returns true if written.
     * Switch to append a history (up to [MAX_PERSONA_HISTORY]). Repeated writing of the same personality will not be appended; write a temporary file first and then change the name.
     */
    @Synchronized
    fun setPersona(conversationId: String, personaId: String?, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = personaFile(conversationId)
        if (personaId == null) {
            val ok = !f.exists() || f.delete()
            if (ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!PersonaStore.isValidId(personaId)) return false
        val previous = persona(conversationId)
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, json.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** Which foreground conversation the front-end active sub-dialogue [id] belongs to; if it is not a sub-dialogue, it is null if it cannot be read. Put it in `<id>.desk_parent`. */
    @Synchronized
    fun deskParent(id: String): String? =
        runCatching { deskParentFile(id).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.let(::safe)?.takeIf(String::isNotEmpty)

    /**
     * Front desk dialogue [parent] Send active sub-dialogue (saved and not deleted). Deleting foreground conversations does not delete them, they return to the conversation list;
     * The deletion confirmation must truthfully state how many will be left.
     */
    fun deskChildren(parent: String): List<String> {
        val p = safe(parent).ifEmpty { return emptyList() }
        ensureIndex()
        return synchronized(this) {
            metas!!.filter { (id, m) -> m.deskParent == p && m.saved && id !in deleted }.keys.sorted()
        }
    }

    /** A live foreground dialogue is dispatched in this process: its first round may not have been saved, and the sub-dialogue is still hidden under it. */
    private val liveDeskParents = mutableSetOf<String>()

    /** Note that the sub-dialogue [child] is sent by the foreground dialogue [parent]; after that, when the foreground dialogue is still there, [child] will not enter the dialogue list. Deleted conversations remain unchanged. */
    @Synchronized
    fun setDeskParent(child: String, parent: String) {
        if (safe(child) in deleted || safe(parent).isEmpty()) return
        dir.mkdirs()
        liveDeskParents += safe(parent)
        val ok = runCatching { deskParentFile(child).writeText(safe(parent)) }.isSuccess
        touch(child) { it.copy(deskParent = deskParent(child)) }
        if (ok) _changes.tryEmit(child)
    }

    /**
     * Which conversation is shown to the user: The front-end dispatches the active sub-conversation (while the front-end conversation is still there) to the chat to which it belongs, and the rest remains unchanged.
     * Opening, switching, remembering the current conversation, and "in progress" in the sidebar only recognize this, and sub-conversations do not appear directly on the interface.
     */
    fun shownConversation(id: String): String = availableDeskParent(id) ?: id

    /**
     * Foreground conversations that have been saved or dispatched by this process. The parent conversation was deleted, or its record cannot be found after restarting.
     * Chats, calls and usage all fall directly into the sub-conversation itself.
     */
    @Synchronized
    internal fun availableDeskParent(id: String): String? =
        deskParent(id)?.takeIf { parent -> isDeskParentAvailable(parent) { exists(parent) } }

    private inline fun isDeskParentAvailable(parent: String, saved: () -> Boolean): Boolean =
        parent !in deleted && (parent in liveDeskParents || saved())

    /**
     * The project to which this conversation belongs; if it does not exist, cannot be read, or the id is invalid, it will be null. Put it in `<id>.project`.
     * If the side files unexpectedly still exist after the project is deleted, the caller must check [WorkspaceResolver] before using it.
     */
    @Synchronized
    fun projectId(conversationId: String): String? =
        runCatching { projectFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf(ProjectStore::isValidId)

    /** Find members by files next to the project, including saved hidden sub-conversations, archived conversations, and conversations that have been distributed but have not yet been finalized in the first round. */
    internal fun projectConversationIds(projectId: String, active: List<String>): List<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.filter { (id, meta) -> meta.saved && meta.projectId == projectId && id !in deleted }.keys
            (saved + active.filter { projectId(it) == projectId }).toList()
        }
    }

    /** The project to which the binding conversation belongs; null means unbinding (delete the side file). Deleted conversations or illegal item numbers remain unchanged. Returns true if written. */
    @Synchronized
    fun setProject(conversationId: String, projectId: String?): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = projectFile(conversationId)
        if (projectId == null) {
            val existed = f.exists()
            val ok = !existed || f.delete()
            touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
            if (existed && ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!ProjectStore.isValidId(projectId)) return false
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, projectId, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Main model selection for unmaterialized conversations; saved in-process, null key indicates new conversations not yet numbered.
     * It belongs to the same process-level storage as the side files, so the interface reconstruction will not be lost, nor will the ViewModel life cycle be brought into the model settings.
     */
    private val pendingSettings = mutableMapOf<String?, ConversationSettings>()

    @Synchronized internal fun hasPendingMainChoice(id: String?): Boolean = pendingSettings.containsKey(id)

    @Synchronized internal fun pendingMainChoice(id: String?): ModelChoice? = pendingSettings[id]?.main

    /** The entire setting of the unmaterialized conversation cache (main model, thinking gear); null if not. */
    @Synchronized internal fun pendingSettings(id: String?): ConversationSettings? = pendingSettings[id]

    @Synchronized internal fun setPendingSettings(id: String?, settings: ConversationSettings) {
        pendingSettings[id] = settings
    }

    @Synchronized internal fun setPendingMainChoice(id: String?, choice: ModelChoice?) {
        pendingSettings[id] = (pendingSettings[id] ?: ConversationSettings()).copy(main = choice)
    }

    @Synchronized internal fun clearPendingMainChoice(id: String?) {
        pendingSettings.remove(id)
    }

    @Synchronized internal fun movePendingMainChoice(from: String?, to: String?) {
        val settings = pendingSettings.remove(from) ?: return
        pendingSettings[to] = settings
    }

    /** When global roles, backups, or group memberships change, the model configuration directly referenced by the conversation remains under effective ownership. */
    internal fun referencedModelConfigIds(): Set<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.values.mapNotNull { it.mainConfigId }
            val pending = pendingSettings.values.mapNotNull { (it.main as? ModelChoice.Model)?.configId }
            (saved + pending).toSet()
        }
    }

    /**
     * This conversation is the main model used to start the next mission. If you have selected it individually, use your own; if the sub-dialogue sent by the front desk is not selected, follow the corresponding front desk dialogue.
     * Select which file to recognize first if it has not been written into the side file (the same as when fetching the model at the front desk). If there are none, it is null and follows the global situation.
     * Do not write side files to sub-dialogues: sub-dialogues are hidden under the foreground dialogue. If written, these configurations will be counted as being in use by [referencedModelConfigIds].
     */
    fun runMainChoice(conversationId: String): ModelChoice? {
        settings(conversationId).main?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return if (hasPendingMainChoice(parent)) pendingMainChoice(parent) else settings(parent).main
    }

    /** The next task in this dialogue is the main model's thinking mode, with the same rules as [runMainChoice]; Selections that haven't been written into adjacent files are also counted. null follows the global. */
    fun runReasoningEffort(conversationId: String): String? {
        (pendingSettings(conversationId) ?: settings(conversationId)).effort?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return (pendingSettings(parent) ?: settings(parent)).effort
    }

    /** This dialog's own running settings; if there are no side files or cannot be read, all will be followed. */
    @Synchronized
    fun settings(conversationId: String): ConversationSettings = runCatching {
        val f = settingsFile(conversationId).takeIf { it.isFile } ?: return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        ConversationSettings(main, str(o, "effort")?.takeIf(String::isNotEmpty))
    }.getOrDefault(ConversationSettings())

    /**
     * Change the running settings for the next task of this conversation; the default setting deletes side files and leaves no empty files.
     * Non-default settings write temporary files first and then atomically replace them; if failure occurs, retain the full previous selection.
     */
    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = settingsFile(conversationId)
        val ok = runCatching {
            if (settings == ConversationSettings()) {
                !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
            } else {
                dir.mkdirs()
                val json = buildJsonObject {
                    settings.main?.let { choice ->
                        put("main", buildJsonObject {
                            put("kind", if (choice is ModelChoice.Model) "model" else "group")
                            put("id", when (choice) {
                                is ModelChoice.Model -> choice.configId
                                is ModelChoice.Group -> choice.groupId
                            })
                        })
                    }
                    settings.effort?.let { put("effort", it) }
                }
                AtomicFiles.write(f, json.toString(), durable = false)
                true
            }
        }.getOrDefault(false)
        touch(conversationId) { it.copy(mainConfigId = mainConfigId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Copy the turn of [sourceId] into a new conversation [targetId], up to [throughTurn] (starting from 0, inclusive).
     * Returns false when the source does not exist, source file is corrupted, [throughTurn] is out of bounds, the target already exists, or history writes failed.
     * Lost private files are not brought into new conversations, and the file name is returned by [onMissingFiles].
     * [title] When not blank, write a new dialogue title; [origin] Write `<targetId>.branch` when not empty.
     * The title, web page source, and branch source are all side files. If you cannot write them in, it will not affect the conversation itself, which has been copied.
     */
    @Synchronized
    fun branch(
        sourceId: String,
        targetId: String,
        throughTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, throughTurn, includeTurn = true, title, origin, checkActive, onMissingFiles)

    /**
     * Copy [sourceId] from the previous round before [[beforeTurn] (excluding this round) into a new conversation [targetId] for "re-ask from user message."
     * When [beforeTurn] is 0, the new dialogue has not yet had a turn (the same as the newly opened dialogue, which does not enter the side column list). The first round of this dialogue will not be counted until the first sentence is saved.
     * The remaining conditions are the same as [branch].
     */
    @Synchronized
    fun branchBefore(
        sourceId: String,
        targetId: String,
        beforeTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, beforeTurn, includeTurn = false, title, origin, checkActive, onMissingFiles)

    /** [branch] and [[branchBefore] are shared: copy the previous [turn] turn of [sourceId] (and this round for [includeTurn]), then write the title, webpage source, and branch source. */
    private fun copyBranch(
        sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?,
        checkActive: () -> Unit, onMissingFiles: (List<String>) -> Unit,
    ): Boolean {
        val source = file(sourceId)
        if (!source.isFile || file(targetId).exists()) return false
        val records = try { read(source) } catch (_: IOException) { null } ?: return false
        if (turn !in records.indices) return false
        val missing = mutableSetOf<String>()
        val present = mutableMapOf<String, Boolean>()
        val history = records.take(if (includeTurn) turn + 1 else turn).map { (savedTurn, files) ->
            checkActive()
            savedTurn to files.filter { shared ->
                val exists = present.getOrPut(shared.uri) {
                    // Permissions or other I/O issues do not prove file loss; Skip only if it is confirmed to not exist.
                    runCatching {
                        val kept = keptFiles?.file(shared.uri)
                        kept == null || !Files.notExists(kept.toPath(), LinkOption.NOFOLLOW_LINKS)
                    }.getOrDefault(true)
                }
                if (!exists) missing += shared.name
                exists
            }
        }
        checkActive()
        try { write(targetId, history, atomic = true) } catch (_: IOException) { return false }
        deleted -= safe(targetId)
        title?.let { writeTitle(targetId, it) }
        pageOrigin(sourceId)?.let { setPageOrigin(targetId, it) }
        // Personality and project belonging follow dialogue; Switch records without copying; start a new conversation from the current one
        persona(sourceId)?.let { setPersona(targetId, it.personaId) }
        projectId(sourceId)?.let { setProject(targetId, it) }
        settings(sourceId).takeIf { it != ConversationSettings() }?.let { setSettings(targetId, it) }
        origin?.let { writeBranchOrigin(targetId, it) }
        onMissingFiles(missing.toList())
        return true
    }

    /** Branch source: which round of dialogue it branched off from; No, unreadable is null. Put it in `<id>.branch`. */
    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = runCatching {
        val f = branchFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    /** Write the source of the branch; Write temporary files first, then rename them; if you get killed halfway through, you won't leave a single file behind. */
    private fun writeBranchOrigin(conversationId: String, origin: BranchOrigin) {
        dir.mkdirs()
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatching {
            AtomicFiles.write(branchFile(conversationId), json.toString(), durable = false,
                move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        touch(conversationId) { it.copy(branch = branchOrigin(conversationId)) }
    }

    /** When files are corrupted, treat them as empty conversations so they don't block new tasks. */
    @Synchronized
    fun turns(conversationId: String): List<Turn> = records(conversationId).map { it.first }

    private fun callsFile(id: String) = File(dir, "${file(id).name}.calls")
    private val callsJson = Json { ignoreUnknownKeys = true }

    /** For voice calls in this conversation ([ConversationCall]), press the call order; if there is no call or cannot be read, it will be empty. */
    fun calls(conversationId: String): List<ConversationCall> = runCatching {
        val f = callsFile(conversationId).takeIf { it.isFile } ?: return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    /** Record (or update a call with the same number); Delete along with the conversation file. After writing, send it once [changes]. */
    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) {
        if (safe(conversationId) in deleted) return
        val next = calls(conversationId).upsert(call)
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(callsFile(conversationId), callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), next), durable = false)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
    }

    /** The call record of this conversation should be re-read once you have written it down. */
    fun observeCalls(conversationId: String): Flow<List<ConversationCall>> =
        changes.filter { it == conversationId }.map { calls(conversationId) }
            .onStart { emit(calls(conversationId)) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** This conversation has saved content (there is a conversation file); empty number and unreadable are false. */
    @Synchronized
    fun exists(conversationId: String): Boolean = file(conversationId).isFile

    /** Each round is accompanied by the files (file cards) exported for that round. */
    @Synchronized
    fun records(conversationId: String): List<Pair<Turn, List<SharedFile>>> {
        val f = file(conversationId)
        if (!f.isFile) return emptyList()
        return read(f).orEmpty()
    }

    internal data class RecordsSnapshot(
        val conversations: List<Pair<String, List<Pair<Turn, List<SharedFile>>>>>,
        val hasReadFailures: Boolean,
    )

    /** Read all saved conversations; If a single file cannot be read, retain the remaining results and mark failure. */
    @Synchronized
    internal fun allRecords(): RecordsSnapshot {
        val exists = runCatching { dir.exists() }.getOrElse { return RecordsSnapshot(emptyList(), true) }
        if (!exists) return RecordsSnapshot(emptyList(), false)
        val files = runCatching { dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) } }.getOrNull()
            ?: return RecordsSnapshot(emptyList(), true)
        var failed = false
        val conversations = files.sortedBy { it.name }.mapNotNull { f ->
            val records = runCatching { read(f) }.getOrNull()
            if (records == null) {
                failed = true
                null
            } else f.nameWithoutExtension to records
        }
        return RecordsSnapshot(conversations, failed)
    }

    /** Returns null if it cannot be read (not a JSON array). */
    private fun read(f: File): List<Pair<Turn, List<SharedFile>>>? = try {
        ConversationCodec.decode(readConversation(f))
    } catch (e: SerializationException) {
        null
    }

    /** An entire conversation moved from elsewhere is written in at once ([turns] arranged by time); if this conversation already exists, it will not be moved and false will be returned. */
    @Synchronized
    fun import(conversationId: String, turns: List<Turn>): Boolean {
        if (file(conversationId).isFile || turns.isEmpty()) return false
        deleted -= safe(conversationId)
        write(conversationId, turns.map { it to emptyList() })
        return true
    }

    /**
     * Add one round to the conversation. When there is a new round, there is another movement, and archived conversations are automatically unarchived (consistent with mainstream chat software);
     * Just changing [updateTurn] that already exists in that round does not count.
     *
     * Foreground conversations and tasks run with the conversation generation [runEpoch] recorded when sending or enqueuing, which is checked here (within the same lock) against the current generation.
     * If it doesn't match, it means the dialogue was deleted mid-run. This round is silently discarded, the tombstone is not removed, and the dialogue file is not rewritten, returning false.
     * After deletion, the newly triggered plan gets the new generation and is still written; reminders and other writes that have not been sent [runEpoch] are not affected.
     *
     * Returns whether this round is actually written; the caller needs to know whether it is discarded by the generation check and look at the return value.
     */
    @Synchronized
    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList(), runEpoch: Long? = null): Boolean {
        if (runEpoch != null && runEpoch != readEpoch(conversationId)) return false
        bumpArchiveVersion(conversationId)
        deleted -= safe(conversationId)
        // Unarchive first and then write: What is read in the changes sent by write is the state after unarchiving.
        archiveFile(conversationId).delete()
        touch(conversationId) { it.copy(archivedAt = null) }
        val f = file(conversationId)
        val prior = if (f.isFile) read(f) else emptyList()
        if (prior == null) {
            // Move the damaged files aside and leave them without overwriting them with new content
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, dedupe = false)
        }
        // The new round records the time it was saved; the timestamps that come with them are kept as they are.
        val pendingEdit = pendingEditMetadata.remove(conversationId)
        val withEdit = if (pendingEdit != null && pendingEdit.first == turn.userText && pendingEdit.second.isNotEmpty()) {
            turn.copy(editHistory = pendingEdit.second.takeLast(MAX_EDIT_HISTORY))
        } else turn
        val stored = if (withEdit.atMs == null) withEdit.copy(atMs = clock()) else withEdit
        write(conversationId, insertByTime(prior.orEmpty(), stored to files))
        return true
    }

    private val pendingEditMetadata = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    /**
     * Resend after editing: The next round in which this conversation is saved ([expectedUserText] in the case of the user) will bring the previous version [history].
     * Once reposted, it will no longer be "edited but not reposted", so only the history will be left without marking [Turn.edited].
     */
    fun carryEditHistory(conversationId: String, expectedUserText: String, history: List<String>) {
        if (history.isEmpty()) pendingEditMetadata.remove(conversationId)
        else pendingEditMetadata[conversationId] = expectedUserText to history.takeLast(MAX_EDIT_HISTORY)
    }

    /**
     * Insert the conversation according to the time of speaking: put the last one no later than the round after it, and press the save in at the same time.
     * An ordinary round (the moment is now) still follows last; The late round (write only when hanging up during the call, only after the chat reply)
     * Arrange it back to the position where it was said, and do not run behind the task report that was written in during the period. There is no time when old records do not block the position.
     */
    private fun insertByTime(records: List<Pair<Turn, List<SharedFile>>>, record: Pair<Turn, List<SharedFile>>): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
    }

    /** Change the round numbered to [runId] (the ending, memory and skill tips will be added after the mission); if you can’t find it, don’t move. */
    @Synchronized
    fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) {
        val f = file(conversationId)
        if (!f.isFile) return
        val records = read(f) ?: return
        if (records.none { it.first.runId == runId }) return
        write(conversationId, records.map { (t, fs) -> (if (t.runId == runId) transform(t) else t) to fs })
    }

    /** In-place edit of a sent user message at [turnIndex]; keeps reply and later turns intact. */
    @Synchronized
    fun editTurnUserText(conversationId: String, turnIndex: Int, newUserText: String): Boolean {
        if (safe(conversationId) in deleted) return false
        if (newUserText.isBlank()) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (turnIndex !in records.indices) return false
        if (records[turnIndex].first.userText == newUserText) return true
        val updated = records.toMutableList()
        updated[turnIndex] = updated[turnIndex].let { (t, fs) ->
            val history = (t.editHistory + t.userText).takeLast(MAX_EDIT_HISTORY)
            t.copy(userText = newUserText, edited = true, editHistory = history) to fs
        }
        write(conversationId, updated)
        return true
    }

    /** Truncate [conversationId] starting at [fromTurn] (inclusive), dropping that turn and all later turns. */
    @Synchronized
    fun truncateFrom(conversationId: String, fromTurn: Int): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (fromTurn !in records.indices) return false
        write(conversationId, records.take(fromTurn))
        cleanKeptFiles(conversationId, records.drop(fromTurn).flatMap { it.second })
        return true
    }

    /** When the memory is deleted or all cleared: remove the prompts and "used" records pointing to these entries; remove all when [ids] is null. */
    fun stripMemory(ids: Set<String>?) {
        ensureIndex()
        synchronized(this) {
            // The summary indicates which memories each dialogue points to: only read and write dialogues that actually reference them (read this first if you have not read the text)
            val targets = metas!!.entries.map { it.key to it.value }.filter { (id, stat) ->
                val m = runCatching { withBody(id, stat) }.getOrDefault(stat)
                m.saved && (!m.bodyKnown || m.memoryIds.isNotEmpty()) && (ids == null || !m.bodyKnown || m.memoryIds.any { it in ids })
            }.map { it.first }
            targets.forEach { id ->
                val records = read(file(id)) ?: return@forEach
                fun keep(m: String) = ids != null && m !in ids
                val stripped = records.map { (t, fs) -> t.copy(memoryNotes = t.memoryNotes.filter { keep(it.memoryId) }, usedMemory = t.usedMemory.filter(::keep)) to fs }
                if (stripped != records) write(id, stripped)
            }
        }
    }

    private fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>, atomic: Boolean = false) {
        bumpArchiveVersion(conversationId)
        messageTimes.remove(file(conversationId).name)
        dir.mkdirs()
        // Write the temporary file first and then rename it. If it is killed in the middle of writing, half of the file will not be left.
        val target = file(conversationId)
        val text = ConversationCodec.encode(all)
        if (atomic) {
            // When a branch fails, no half of the history is left behind.
            val temp = AtomicFiles.tempFor(target)
            try {
                AtomicFiles.write(target, text, durable = false)
            } finally {
                temp.delete()
            }
        } else {
            AtomicFiles.write(target, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        touch(conversationId) { it.withRecords(all, file(conversationId).lastModified()) }
        _changes.tryEmit(conversationId)
    }

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** The maximum number of previous versions of each message left. */
        const val MAX_EDIT_HISTORY = 10
        /** The share shared by the App process (reading and writing are serialized in its lock). */
        fun shared(context: Context): ConversationStore = (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).conversations

        /** `current` The value in the file that indicates "open a new conversation that has not yet been spoken" (the conversation number will only be alphanumeric, `-`, `_`, and will not collide). */
        private const val CURRENT_FRESH = "fresh"

        /** The maximum number of personality switching records left is this many. */
        private const val MAX_PERSONA_HISTORY = 50
        /** Talk about your own running settings; Not a single round of conversation, no listing, archiving, or exporting. */
        private const val SETTINGS_SUFFIX = ".settings.json"
        private const val DESK_PARENT_SUFFIX = ".desk_parent"
    }

    // The id comes from newConversation or is passed in from outside. Only safe characters are left to avoid spelling out the path outside the directory.
    private fun file(id: String) = File(dir, "${safe(id)}.json")
    private fun titleFile(id: String) = File(dir, "${safe(id)}.title")
    /** The title is a tag set by the model; it follows the conversation file name and is deleted when the conversation is deleted. */
    private fun autoTitleFile(id: String) = File(dir, "${safe(id)}.json.title_auto")
    private fun pinFile(id: String) = File(dir, "${safe(id)}.pin")
    private fun pageFile(id: String) = File(dir, "${safe(id)}.page")
    private fun branchFile(id: String) = File(dir, "${safe(id)}.branch")
    private fun archiveFile(id: String) = File(dir, "${safe(id)}.archive")
    private fun restoreFile(id: String) = File(dir, "${safe(id)}.restored")
    private fun personaFile(id: String) = File(dir, "${safe(id)}.persona")
    private fun projectFile(id: String) = File(dir, "${safe(id)}.project")
    private fun deskParentFile(id: String) = File(dir, "${safe(id)}$DESK_PARENT_SUFFIX")
    private fun settingsFile(id: String) = File(dir, "${safe(id)}$SETTINGS_SUFFIX")

    /** The current conversation of the user is in [CurrentChat]; If not `.json`, do not enter [[list]. */
    private fun currentFile() = File(dir, "current")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    /** The most recent time the archive was manually undone; Automatic archiving grants it a grace period. */
    val restoredAt: Long? = null,
    /** The project number to which it belongs; independent dialogue is null. */
    val projectId: String? = null,
    /** The number of rounds this conversation has been in; filled in when querying the read-only console, 0 for normal lists. */
    val turnCount: Int = 0,
    /** Which AI said the first sentence (dialogue opened by another AI); the one opened in ULTRON-PRO is null. */
    val via: String? = null,
) {
    /** The source written in the subtitle of the side column, "Conversation with other AIs": If opened by other AI, write "Jing...", if opened by CLI (`mcp-` dialogue), write "Computer handed over"; neither is null. */
    val origin: Origin? get() = via?.takeIf { it.isNotBlank() }?.let { Origin.Via(it) }
        ?: Origin.Computer.takeIf { com.wangzan101.ultronpro.core.remote.RemoteTaskService.isConversation(id) }

    sealed interface Origin {
        data class Via(val name: String) : Origin
        data object Computer : Origin
    }
}

/** Personas and switching records for conversations; The personality itself is in PersonaStore, where only the ID is stored. */
data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

/** A personality switch: [from] is null to switch from the default. */
data class PersonaSwitch(val at: Long, val from: String?, val to: String)

/** Branch source: branched from the [parentTurn] round (starting from 0) of [parentId]; when [afterTurn] is false, it is copied to before this round (requested from the user message in phase 2). */
data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

/**
 * Which conversation the user is in at the moment: The one that is newly opened in the App and has not spoken yet is [Fresh], the one that is being read (or just started or continued in the suspension capsule) is [Open]; there is no record (never entered ULTRON-PRO, old version) is null.
 * Based on this, the floating capsule picks up the one it should pick up, instead of guessing based on "which conversation file was last written" - the newly opened conversation does not have a file yet, and the guessed one will be the previous one.
 */
sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

/** Which page the conversation starts from: URL, host name, page title (empty string if not). */
data class PageOrigin(val url: String, val host: String, val title: String = "")
