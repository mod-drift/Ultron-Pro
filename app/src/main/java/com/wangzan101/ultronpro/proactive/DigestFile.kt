package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.DigestData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * Summarize the daily news and accumulate sentences (see [com.wangzan101.ultronpro.core.proactive.DigestPool]) and save the entire copy as `proactive/digest.bin`
 * (Plaintext, officially used `PlainData.codec("ultronpro-proactive-digest")`, taken away with system backup and device replacement). The sentences were written by the model following the notice, describing things sent by others:
 * Just like the notification log, if the files are indeed corrupted, delete them directly and save them without renaming; The unreadable ones (the keystore is busy, key retrieval error) are thrown as usual, but the file remains untouched—
 * Which are considered bad views.
 */
class DigestFile(dir: File, private val cipher: KeyCipher) : DigestStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    @Synchronized
    override fun load(): DigestData {
        if (!file.exists()) return DigestData()
        val bytes = file.readBytes() // If it can't be read, it's an IO failure, so it will be thrown as usual
        return StoreCodec.read(bytes, cipher, DigestData.serializer(), VERSION) ?: run {
            wipe()
            DigestData()
        }
    }

    @Synchronized
    override fun save(data: DigestData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(DigestData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        /** What edition is this archive currently written? If you read the update, don't touch it (see [StoreCodec]). Changed the wording; adding one when reading old code causes errors or loses things. */
        const val VERSION = 1
        const val FILE = "digest.bin"
        const val KEY_ALIAS = "ultronpro-proactive-digest"
    }
}
