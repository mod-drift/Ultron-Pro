package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.NoticeJournal
import com.wangzan101.ultronpro.core.proactive.NoticeJournalData
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The notification log (the original text of the notice summarizing the day's news, see [com.wangzan101.ultronpro.core.proactive.NoticeJournal]) is encrypted in full
 * `proactive/journal.bin` (AES-GCM, officially `KeystoreKeyCipher("ultronpro-proactive-journal")`), and the topic pool and contacts each use their own keys.
 * Inside are the title and body of the notice, with a maximum stay of two days. Rename atoms after writing temporary files.
 *
 * One difference from topic pools: if a file is indeed corrupted, **delete it directly** and save it as not renamed—this is the original text sent by someone else, leaving no invisible or deleteable copy.
 * Items that cannot be read now (such as busy keystores, error in key retrieval) are thrown as usual, and files remain untouched (which counts as bad [StoreCodec]); If you can't read it or haven't written it for two days, delete it.
 */
class NoticeJournalFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : NoticeJournalStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read aloud; No files, or files are corrupted (deleted) and null. */
    @Synchronized
    override fun load(): NoticeJournalData? {
        if (!file.exists()) return null
        val data = try {
            StoreCodec.read(file.readBytes(), cipher, NoticeJournalData.serializer(), VERSION)
        } catch (e: Exception) {
            // If you can't read it now, the document won't move, just throw it out as usual. But the original text should only be kept for two days—this document hasn't been written for two days, so it's full of expired documents,
            // Unable to read or let it lie idle: delete it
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

    /** Delete entire documents (documents and temporary files); If you can't read it, you can also delete it. */
    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        /** What edition is this archive currently written? If you read the update, don't touch it (see [StoreCodec]). Changed the wording; adding one when reading old code causes errors or loses things. */
        const val VERSION = 1
        const val FILE = "journal.bin"
        const val KEY_ALIAS = "ultronpro-proactive-journal"
    }
}
