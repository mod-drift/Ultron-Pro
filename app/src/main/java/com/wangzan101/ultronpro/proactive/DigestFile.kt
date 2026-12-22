package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.DigestData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The entire sentence (see [com.wangzan101.ultronpro.core.proactive.DigestPool]) saved by the current message is stored as `proactive/digest.bin`
 * (Plain text, officially used as `PlainData.codec("ultronpro-proactive-digest")`, taken away with system backup and replacement). The sentence is written by the model according to the notice, and it talks about things sent by others:
 * Like the notification log, files that are indeed corrupted are deleted directly and saved without changing the name; files that cannot be read at the moment (the keystore is busy, an error occurs when retrieving the key) will be thrown as usual, and the files will not move——
 * What is considered bad [StoreCodec].
 */
class DigestFile(dir: File, private val cipher: KeyCipher) : DigestStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    @Synchronized
    override fun load(): DigestData {
        if (!file.exists()) return DigestData()
        val bytes = file.readBytes() // It's a IO failure. Throw it as usual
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
        /** What version is this save currently written in? If you read an update, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost. */
        const val VERSION = 1
        const val FILE = "digest.bin"
        const val KEY_ALIAS = "ultronpro-proactive-digest"
    }
}
