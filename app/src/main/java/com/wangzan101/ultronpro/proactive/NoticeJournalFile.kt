package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeJournalData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * Notification log (the original text of the notification for which the message was summarized on the day can be found in [com.wangzan101.ultronpro.core.proactive.NoticeJournal]) as a whole encrypted
 * `proactive/journal.bin` (AES-GCM, officially using `KeystoreKeyCipher("ultronpro-proactive-journal")`), uses separate keys for topic pools and contacts.
 * Inside is the title and text of the notice, which should be kept for up to two days. Atomic rename after writing temporary file.
 *
 * One thing that is different from the topic pool: **Delete** the files that are really broken, and save them without changing the name - this is the original text sent by others, and there is no copy that cannot be seen or deleted.
 * If it cannot be read at the moment (the keystore is busy, there is an error in retrieving the key), it will be thrown as usual, and the file will not move (which is considered bad [StoreCodec]); if it cannot be read all the time, and the file has not been written for two days, delete it.
 */
class NoticeJournalFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : NoticeJournalStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read out; there is no file, or the file is damaged (deleted) and is null. */
    @Synchronized
    override fun load(): NoticeJournalData? {
        if (!file.exists()) return null
        val data = try {
            StoreCodec.read(file.readBytes(), cipher, NoticeJournalData.serializer(), VERSION)
        } catch (e: Exception) {
            // I can't read it at this point: the document is still in motion, and it's thrown out as usual. But the original text should be left for two days -- it's not written for two days, and it's all over the clock
            // It cannot be read and cannot be left lying around forever: delete
            if (clock() - file.lastModified() > NoticeJournal.KEEP_MS) wipe()
            throw e
        }
        if (data == null) wipe()
        return data
    }

    @Synchronized
    override fun save(data: NoticeJournalData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(NoticeJournalData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** Delete the entire file (files and temporary files); it can also be deleted even if it cannot be read. */
    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        /** What version is this save currently written in? If you read an update, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost. */
        const val VERSION = 1
        const val FILE = "journal.bin"
        const val KEY_ALIAS = "ultronpro-proactive-journal"
    }
}
