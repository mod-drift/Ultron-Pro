package com.wangzan101.ultronpro.memory

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.sandbox.SkillsSync
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryNote
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.learn.memory.ProfileStore
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import com.wangzan101.ultronpro.backup.PlainData
import com.wangzan101.ultronpro.skills.PersonalSkillFiles
import com.wangzan101.ultronpro.knowledge.AppKnowledgeFiles
import com.wangzan101.ultronpro.knowledge.FileScreenMapStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/** The prompt under the result card after a run is completed; press the run number to link to that question and answer. */
data class RunNotes(
    val conversationId: String,
    val runId: String,
    val memoryNotes: List<MemoryNote> = emptyList(),
    val usedMemory: List<String> = emptyList(),
    val skillNotes: List<SkillNote> = emptyList(),
)

/**
 * The request for "Memory and Skills" (see on the result card): [draftId] is a draft of skills to be read
 * [import] is a skill file shared by the system. When you come in, open the import page to preview it.
 */
data class MemoryOpen(val draftId: String? = null, val import: com.wangzan101.ultronpro.skills.ui.SkillImportRequest? = null)

/**
 * Memory storage, personal skills, switch and result card prompts. Created by App and given by [Owner]: several parallel tasks share the same [MemoryStore],
 * Writes serially by its own lock. The first time it is accessed, the disk will be read and decrypted, so do not adjust it on the main thread.
 */
class MemoryRuntime(context: Context) {
    private val app = context.applicationContext

    private var file: EncryptedMemoryFile? = null
    private var store: MemoryStore? = null
    private var skills: PersonalSkillFiles? = null
    private var profile: ProfileStore? = null
    private var appKnowledge: AppKnowledgeFiles? = null
    private var screenMaps: FileScreenMapStore? = null
    private var taskMemoryFile: TaskMemoryFile? = null
    private var taskMemory: TaskMemoryStore? = null

    /** The learning after the task ends is run here: it will not be canceled when the service exits. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _notes = MutableStateFlow<Map<String, RunNotes>>(emptyMap())
    /** Run number → Prompt; the interface is displayed under the result card accordingly. */
    val notes: StateFlow<Map<String, RunNotes>> = _notes.asStateFlow()

    private val _open = MutableStateFlow<MemoryOpen?>(null)
    val openRequest: StateFlow<MemoryOpen?> = _open.asStateFlow()

    fun requestOpen(o: MemoryOpen?) { _open.value = o }

    fun publish(n: RunNotes) = _notes.update { it + (n.runId to n) }

    /**
     * Memorize entries and get prompt text for result cards. When accessing for the first time, the disk is read and decrypted in the background, and it is empty before reading;
     * Then follow the storage changes.
     */
    fun items(): StateFlow<List<MemoryItem>> {
        val out = MutableStateFlow<List<MemoryItem>>(emptyList())
        scope.launch(Dispatchers.IO) { runCatching { store() }.getOrNull()?.items?.collect { out.value = it } }
        return out.asStateFlow()
    }

    @Synchronized fun file(): EncryptedMemoryFile =
        file ?: EncryptedMemoryFile(app.filesDir, PlainData.codec(KEY_ALIAS), System::currentTimeMillis).also { file = it }

    @Synchronized fun store(): MemoryStore =
        store ?: MemoryStore(
            file(), System::currentTimeMillis, { UUID.randomUUID().toString() },
        ).also { store = it }

    @Synchronized fun skills(): PersonalSkillFiles =
        skills ?: PersonalSkillFiles(app.filesDir).also { skills = it }

    @Synchronized fun profile(): ProfileStore =
        profile ?: ProfileStore(FileProfileBackend(File(app.filesDir, "memory/profile.bin"), PlainData.codec(KEY_ALIAS)), ids = { UUID.randomUUID().toString() }).also { profile = it }

    @Synchronized fun appKnowledge(): AppKnowledgeFiles =
        appKnowledge ?: AppKnowledgeFiles(app.filesDir).also { appKnowledge = it }

    @Synchronized fun screenMaps(): FileScreenMapStore =
        screenMaps ?: FileScreenMapStore(app.filesDir).also { screenMaps = it }

    @Synchronized fun taskMemoryFile(): TaskMemoryFile =
        taskMemoryFile ?: TaskMemoryFile(app.filesDir, PlainData.codec(KEY_ALIAS), System::currentTimeMillis).also { taskMemoryFile = it }

    @Synchronized fun taskMemory(): TaskMemoryStore =
        taskMemory ?: TaskMemoryStore(taskMemoryFile(), System::currentTimeMillis, { UUID.randomUUID().toString() }).also { taskMemory = it }

    /**
     * "All clear": memory, remaining bad documents, personal skills and drafts are deleted and memory keys are rebuilt; the reminder in the conversation is removed.
     * The skill directory of the sandbox is synchronized for the last time, and the scripts and reference materials for imported skills are not left in it; the caller is placed on the background thread.
     */
    fun wipeAll() {
        wipeFiles()
        // Without locking this object, wait: sync permission to have a sandbox catalogue, and other tasks during the period of time, take memories and personal skills
        runCatching { runBlocking { SkillsSync.sync(SandboxDirs(app)) { SandboxState.get(app).status.value is SandboxStatus.Ready } } }
            .onFailure { UltronProLog.w(TAG, "skill sync after clearing everything failed", it) }
    }

    @Synchronized private fun wipeFiles() {
        store().clearAll()
        file().wipe()
        taskMemory().clearAll()
        taskMemoryFile().wipe()
        skills().clearAll()
        File(app.filesDir, "knowledge/app-drafts").deleteRecursively()
        File(app.filesDir, "knowledge/apps").deleteRecursively()
        stripMemory(null)
        _notes.update { m -> m.mapValues { (_, n) -> n.copy(skillNotes = emptyList()) } }
    }

    /** Deleted these memories ([ids] is null = all): they are no longer mentioned in result cards and conversation files. */
    fun stripMemory(ids: Set<String>?) {
        fun keep(id: String) = ids != null && id !in ids
        _notes.update { m -> m.mapValues { (_, n) -> n.copy(memoryNotes = n.memoryNotes.filter { keep(it.memoryId) }, usedMemory = n.usedMemory.filter(::keep)) } }
        runCatching { ConversationStore.shared(app).stripMemory(ids) }
    }

    /** Gives the Application in the process. */
    interface Owner {
        val memory: MemoryRuntime
    }

    companion object {
        const val KEY_ALIAS = "ultronpro-memory"
        private const val TAG = "MemoryRuntime"

        fun of(context: Context): MemoryRuntime = (context.applicationContext as? Owner)?.memory
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement MemoryRuntime.Owner to give the memory runtime")
    }
}
