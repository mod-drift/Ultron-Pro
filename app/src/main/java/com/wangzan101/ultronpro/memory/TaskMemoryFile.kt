package com.wangzan101.ultronpro.memory

import android.security.keystore.UserNotAuthenticatedException
import com.wangzan101.ultronpro.core.learn.memory.TaskMemory
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryPersistence
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStoreException
import java.security.ProviderException

/**
 * The cross-session task summary is saved in `task_memory/task_memory.bin`, which is read and written by [cipher]; officially used `PlainData.codec("ultronpro-memory")` (plain text).
 * The same method as the memory file: rename the temporary file atomically after writing it. If it cannot be opened (the key is lost) or the content is damaged, it will not be overwritten. Rename it and save it, and start from scratch.
 * This is the experience cache written by the machine. If it is broken, it will silently start from empty without popping up the prompt.
 */
class TaskMemoryFile(
    dir: File,
    private val cipher: KeyCipher,
    private val clock: () -> Long,
) : TaskMemoryPersistence {
    private val memDir = File(dir, "task_memory")
    private val file = File(memDir, FILE)
    private val tmp = File(memDir, "$FILE.tmp")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(TaskMemory.serializer())

    @Synchronized
    override fun load(): List<TaskMemory> {
        if (!file.exists()) return emptyList()
        val bytes = file.readBytes()
        return try {
            json.decodeFromString(serializer, cipher.decrypt(bytes).toString(Charsets.UTF_8))
        } catch (e: Exception) {
            // The fact that the key library is not available at once is not the same as the file is broken: throw it out, read it again next time, never save
            if (e is UserNotAuthenticatedException || e is KeyStoreException || e is ProviderException) throw e
            moveAside()
            emptyList()
        }
    }

    @Synchronized
    override fun save(items: List<TaskMemory>) {
        memDir.mkdirs()
        val bytes = cipher.encrypt(json.encodeToString(serializer, items).toByteArray(Charsets.UTF_8))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** " Clear All": delete task summary file (including the remaining bad file). Key reconstruction is done by the caller after the aliases are deleted. */
    @Synchronized
    fun wipe() {
        memDir.listFiles()?.forEach { it.delete() }
    }

    private fun moveAside() {
        AtomicFiles.quarantine(file, AtomicFiles.Quarantine.MoveBroken, now = clock())
    }

    private companion object {
        const val FILE = "task_memory.bin"
    }
}
