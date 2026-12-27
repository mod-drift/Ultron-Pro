package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.TopicPoolData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The summarized topic pool is stored as a whole `proactive/topics.bin` (plaintext, formally `PlainData.codec("ultronpro-proactive-topics")`).
 * It only shows the topic name, type, count, and time, without notifying the original text. Follow the method of [com.wangzan101.ultronpro.memory.EncryptedMemoryFile]:
 * Rename atoms after writing temporary files; If it really breaks, rename it and save it, starting from empty; If it can't be read at this time (the keystore is busy, key retrieval errors), throw it as usual, and the file won't be moved (see which ones are considered bad [StoreCodec]).
 * Saved old files cannot be seen or restored in the interface; they are just a backup: when the user deletes anything, they delete it together ([[dropBroken]), when "clear all," the entire file is deleted ([wipe]).
 */
class TopicPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : TopicPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read aloud; No files are empty pools. Bad files saved as a separate file are also empty pools. */
    @Synchronized
    override fun load(): TopicPoolData {
        if (!file.exists()) return TopicPoolData()
        val bytes = file.readBytes() // If it can't be read, it's an IO failure, so it will be thrown as usual
        return StoreCodec.read(bytes, cipher, TopicPoolData.serializer(), VERSION) ?: run {
            moveAside()
            TopicPoolData()
        }
    }

    @Synchronized
    override fun save(data: TopicPoolData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(TopicPoolData.serializer(), data, versionOf(data)))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** Delete the saved old file (`$FILE.broken-…`). */
    @Synchronized
    override fun dropBroken() {
        poolDir.listFiles { f -> f.name.startsWith("$FILE.broken-") }.orEmpty().forEach(::delete)
    }

    /** Delete the entire file: files, temporary files, and saved old files. */
    @Synchronized
    override fun wipe() {
        delete(file)
        delete(tmp)
        dropBroken()
    }

    private fun delete(f: File) {
        if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    private fun moveAside() {
        AtomicFiles.quarantine(file, AtomicFiles.Quarantine.MoveBroken, now = clock())
    }

    companion object {
        /**
         * What edition is this archive currently written? If you read the update, don't touch it (see [StoreCodec]). Changed the wording; adding one when reading old code causes errors or loses things.
         * 2nd Edition: Added and removed topic titles ([TopicPoolData.merged]). Only the first version of the code can be read, but the next time you save it, you throw it away.
         * The merged names will be repurposed as a new topic.
         */
        const val VERSION = 2

        /** This content should be written according to the edition: if the name is not merged and exactly matches the first version, then write 1 (it can still be read as usual in the old version). */
        fun versionOf(data: TopicPoolData): Int = if (data.merged.isEmpty()) 1 else VERSION
        const val FILE = "topics.bin"
        const val KEY_ALIAS = "ultronpro-proactive-topics"
    }
}
