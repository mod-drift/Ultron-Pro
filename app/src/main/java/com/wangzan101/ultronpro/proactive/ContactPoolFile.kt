package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.ContactPoolData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The summarized contact persons are stored as a whole `proactive/contacts.bin` (plaintext, formally `PlainData.codec("ultronpro-proactive-contacts")`).
 * and topic pools ([TopicPoolFile]) are separated, each using its own key. Inside, there are others' display names (notification titles), types and related tickets, dates, and linked topic IDs.
 * and the identity ID that was deleted and "no longer recorded"; No original text of the news. Follow the method of [com.wangzan101.ultronpro.memory.EncryptedMemoryFile]:
 * Rename atoms after writing temporary files; If it really breaks, rename it and save it, starting from empty; If it can't be read at this time (the keystore is busy, key retrieval errors), throw it as usual, and the file won't be moved (see which ones are considered bad [StoreCodec]).
 * The saved old files are the same as those in [TopicPoolFile]; when the user deletes something, it is deleted as well.
 */
class ContactPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : ContactPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read aloud; No files are empty. Bad files are also empty after saving them as well. */
    @Synchronized
    override fun load(): ContactPoolData {
        if (!file.exists()) return ContactPoolData()
        val bytes = file.readBytes() // If it can't be read, it's an IO failure, so it will be thrown as usual
        return StoreCodec.read(bytes, cipher, ContactPoolData.serializer(), VERSION) ?: run {
            moveAside()
            ContactPoolData()
        }
    }

    @Synchronized
    override fun save(data: ContactPoolData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(ContactPoolData.serializer(), data, VERSION))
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
        /** What edition is this archive currently written? If you read the update, don't touch it (see [StoreCodec]). Changed the wording; adding one when reading old code causes errors or loses things. */
        const val VERSION = 1
        const val FILE = "contacts.bin"
        const val KEY_ALIAS = "ultronpro-proactive-contacts"
    }
}
