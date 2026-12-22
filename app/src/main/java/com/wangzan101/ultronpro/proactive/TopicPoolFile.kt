package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.TopicPoolData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The summarized topic pool is saved in its entirety as `proactive/topics.bin` (plain text, officially used as `PlainData.codec("ultronpro-proactive-topics")`).
 * It only contains the topic name, category, count and time, without the original text of the notification. Follow [com.wangzan101.ultronpro.memory.EncryptedMemoryFile]’s approach:
 * After writing the temporary file, rename it atomically; if it is indeed broken, rename it and save it from scratch; if it cannot be read at the moment (the keystore is busy, there is an error in retrieving the key), it will be thrown as usual, and the file will not move (see [StoreCodec] for what is considered bad).
 * The remaining old file interface does not see or read back, but leaves a bottom: the user deletes everything ([dropBroken]) and deletes everything ([wipe]) when "empty"
 */
class TopicPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : TopicPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read out; no files are in the empty pool. Bad files will also be empty pools after being saved. */
    @Synchronized
    override fun load(): TopicPoolData {
        if (!file.exists()) return TopicPoolData()
        val bytes = file.readBytes() // It's a IO failure. Throw it as usual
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

    /** Delete the old saved file (`$FILE.broken-…`). */
    @Synchronized
    override fun dropBroken() {
        poolDir.listFiles { f -> f.name.startsWith("$FILE.broken-") }.orEmpty().forEach(::delete)
    }

    /** Delete the entire file: files, temporary files, and old files saved separately. */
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
         * Which version is the current writing method of this save? If you read the newer version, do not touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost.
         * Version 2: Added merged topic names ([TopicPoolData.merged]). Only the code of version 1 can be read in, but it will be lost the next time it is saved.
         * The merged name will be renamed into a new topic.
         */
        const val VERSION = 2

        /** According to which version this content should be written: if there are no merged names and they are exactly the same as those written in the first version, just write 1 (it can be read as usual after switching back to the old version). */
        fun versionOf(data: TopicPoolData): Int = if (data.merged.isEmpty()) 1 else VERSION
        const val FILE = "topics.bin"
        const val KEY_ALIAS = "ultronpro-proactive-topics"
    }
}
