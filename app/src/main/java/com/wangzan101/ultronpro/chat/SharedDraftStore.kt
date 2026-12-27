package com.wangzan101.ultronpro.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Private copies of system sharing attachments; [fileName] is generated only by this app and does not retain external paths. */
data class SharedDraftAttachment(val fileName: String, val name: String, val size: Long, val photo: Boolean = true)

/** Shared content in a conversation that has not yet been sent. Only the draft is saved, without any execution status. */
data class SharedDraft(
    val conversationId: String,
    val text: String,
    val attachments: List<SharedDraftAttachment> = emptyList(),
) {
    constructor(conversationId: String, text: String, attachment: SharedDraftAttachment?) :
        this(conversationId, text, listOfNotNull(attachment))

    /** Compatible with single attachment reading; null if there is no attachment. */
    val attachment: SharedDraftAttachment? get() = attachments.firstOrNull()
}

/**
 * The system shares the draft points saved by the conversation. The conversation number is determined by the conversation page; This only handles saving drafts across processes.
 * Metadata is first written as a temporary file before renaming; Attachments are fully copied before writing metadata, and can continue to be edited and sent after external URI authorization expires.
 */
class SharedDraftStore(private val dir: File) {
    private val metadata: File get() = File(dir, METADATA)
    private val importingAttachments = mutableMapOf<String, Int>()

    @Synchronized
    fun read(): SharedDraft? = readAll().lastOrNull()

    @Synchronized
    fun readAll(): List<SharedDraft> {
        val (drafts, pending) = readState()
        if (drafts.isEmpty() && pending == null && metadata.exists()) metadata.delete()
        return drafts
    }

    @Synchronized
    fun readPending(): SharedDraft? = readState().second

    /** Save the backend sharing draft for user confirmation and replacement; The process can be restored when reclaimed during the confirmation popup. */
    @Synchronized
    fun savePending(draft: SharedDraft): Boolean {
        if (!valid(draft)) return false
        val (oldDrafts, oldPending) = readState()
        return write(oldDrafts, draft, oldDrafts, oldPending)
    }

    @Synchronized
    fun clearPending() {
        val (oldDrafts, oldPending) = readState()
        if (oldPending == null) return
        write(oldDrafts, null, oldDrafts, oldPending)
    }

    /** Retain a copy of the file during the workspace import even if the same session receives a new share. */
    @Synchronized
    fun setImporting(fileName: String?, active: Boolean) {
        if (fileName.isNullOrEmpty()) return
        setImporting(listOf(fileName), active)
    }

    /** Retain multiple copies of files during the workspace import even if the same session receives a new share. */
    @Synchronized
    fun setImporting(fileNames: Collection<String>, active: Boolean) {
        for (fileName in fileNames) {
            if (fileName.isEmpty()) continue
            if (active) {
                importingAttachments[fileName] = (importingAttachments[fileName] ?: 0) + 1
            } else {
                val next = (importingAttachments[fileName] ?: 0) - 1
                if (next <= 0) {
                    importingAttachments.remove(fileName)
                    discardFile(fileName)
                } else {
                    importingAttachments[fileName] = next
                }
            }
        }
    }

    /** Before saving, all attachments must be complete regular files in this directory; Do not modify old drafts when failing. */
    @Synchronized
    fun save(draft: SharedDraft): Boolean {
        if (!valid(draft)) return false
        val (old, oldPending) = readState()
        val next = if (old.any { it.conversationId == draft.conversationId }) {
            old.map { if (it.conversationId == draft.conversationId) draft else it }
        } else old + draft
        val nextPending = oldPending?.takeUnless { it.conversationId == draft.conversationId }
        return write(next, nextPending, old, oldPending)
    }

    /** Send or delete only the conversation it belongs to; shared attachments from other sessions remain available. */
    @Synchronized
    fun clear(conversationId: String) {
        val (old, oldPending) = readState()
        val next = old.filterNot { it.conversationId == conversationId }
        val nextPending = oldPending?.takeUnless { it.conversationId == conversationId }
        if (next.size == old.size && nextPending == oldPending) return
        write(next, nextPending, old, oldPending)
    }

    /** Remove an attachment ([fileName] is not empty) or all shared attachments in the conversation ([fileName] is empty). */
    @Synchronized
    fun removeAttachment(conversationId: String, fileName: String? = null) {
        val old = readState().first.firstOrNull { it.conversationId == conversationId } ?: return
        if (old.attachments.isEmpty()) return
        val remaining = if (fileName == null) emptyList() else old.attachments.filterNot { it.fileName == fileName }
        if (remaining.size == old.attachments.size) return
        if (remaining.isEmpty() && old.text.isBlank()) clear(conversationId) else save(old.copy(attachments = remaining))
    }

    /** Delete copies not yet bound to the conversation when canceled; The same file that has been successfully saved cannot be deleted. */
    @Synchronized
    fun discard(attachment: SharedDraftAttachment?) {
        attachment?.let { discardFile(it.fileName) }
    }

    /** Batch cleanup of attachment copies not yet bound to the conversation; Files that have been saved or imported remain unchanged. */
    @Synchronized
    fun discard(attachments: Collection<SharedDraftAttachment>) {
        attachments.forEach { discardFile(it.fileName) }
    }

    private fun discardFile(fileName: String) {
        val (drafts, pending) = readState()
        if (fileName in importingAttachments ||
            drafts.any { d -> d.attachments.any { it.fileName == fileName } } ||
            pending?.attachments?.any { it.fileName == fileName } == true
        ) return
        attachmentFile(fileName)?.delete()
    }

    /** Clear temporary files that interrupted replication, copies that were not bound to the conversation in time, and corrupted metadata. */
    @Synchronized
    fun cleanup() {
        val (drafts, pending) = readState()
        if (drafts.isEmpty() && pending == null && metadata.exists()) metadata.delete()
        val retained = retainedFiles(drafts, pending)
        dir.listFiles()?.forEach { f ->
            if (f.name == METADATA || f.name in retained) return@forEach
            if (f.isFile) f.delete()
        }
    }

    private fun retainedFiles(drafts: List<SharedDraft>, pending: SharedDraft?): Set<String> =
        (drafts.flatMap { d -> d.attachments.map(SharedDraftAttachment::fileName) } +
            pending?.attachments.orEmpty().map(SharedDraftAttachment::fileName) +
            importingAttachments.keys).toSet()

    private fun encodeAttachment(attachment: SharedDraftAttachment): JsonObject = buildJsonObject {
        put("file", attachment.fileName)
        put("name", attachment.name)
        put("size", attachment.size)
        put("photo", attachment.photo)
    }

    private fun encodeDraft(draft: SharedDraft): JsonObject = buildJsonObject {
        put("conversation", draft.conversationId)
        put("text", draft.text)
        if (draft.attachments.isNotEmpty()) {
            put("attachments", JsonArray(draft.attachments.map(::encodeAttachment)))
        }
    }

    private fun write(
        drafts: List<SharedDraft>,
        pending: SharedDraft?,
        oldDrafts: List<SharedDraft>,
        oldPending: SharedDraft?,
    ): Boolean {
        dir.mkdirs()
        if (drafts.isEmpty() && pending == null) {
            if (metadata.exists() && !metadata.delete()) return false
        } else {
            val json = buildJsonObject {
                put("drafts", JsonArray(drafts.map(::encodeDraft)))
                pending?.let { put("pending", encodeDraft(it)) }
            }.toString()
            val tmp = File(dir, "$METADATA.tmp")
            val written = runCatching {
                tmp.writeText(json)
                Files.move(tmp.toPath(), metadata.toPath(), StandardCopyOption.REPLACE_EXISTING)
                metadata.isFile && metadata.readText() == json
            }.getOrDefault(false)
            if (!written) {
                tmp.delete()
                return false
            }
        }
        val retained = retainedFiles(drafts, pending)
        (oldDrafts.flatMap { d -> d.attachments.map(SharedDraftAttachment::fileName) } +
            oldPending?.attachments.orEmpty().map(SharedDraftAttachment::fileName))
            .filterNot { it in retained }
            .forEach { attachmentFile(it)?.delete() }
        return true
    }

    fun attachmentFile(fileName: String): File? {
        if (!fileName.matches(FILE)) return null
        val f = File(dir, fileName)
        return f.takeIf { runCatching { it.canonicalFile.parentFile == dir.canonicalFile }.getOrDefault(false) }
    }

    private fun decodeAttachment(fields: JsonObject, requirePhoto: Boolean): SharedDraftAttachment? {
        fun string(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
        val photo = if (requirePhoto) {
            string(fields, "photo")?.toBooleanStrictOrNull() ?: return null
        } else true
        return SharedDraftAttachment(
            string(fields, "file") ?: return null,
            string(fields, "name") ?: return null,
            string(fields, "size")?.toLongOrNull() ?: return null,
            photo,
        )
    }

    private fun decodeDraft(o: JsonObject): SharedDraft? {
        fun string(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
        val attachments = when {
            "attachments" in o -> {
                val arr = o["attachments"] as? JsonArray ?: return null
                arr.map { element ->
                    val fields = element as? JsonObject ?: return null
                    decodeAttachment(fields, requirePhoto = true) ?: return null
                }
            }
            // Compatible with older single attachment formats and earlier single image formats (image, without photo mark).
            "attachment" in o || "image" in o -> {
                val encoded = o["attachment"] ?: o["image"]
                val fields = encoded as? JsonObject ?: return null
                listOf(decodeAttachment(fields, requirePhoto = "attachment" in o) ?: return null)
            }
            else -> emptyList()
        }
        return SharedDraft(
            string(o, "conversation") ?: return null,
            string(o, "text") ?: return null,
            attachments,
        ).takeIf(::valid)
    }

    private fun readState(): Pair<List<SharedDraft>, SharedDraft?> = runCatching {
        val root = Json.parseToJsonElement(metadata.readText()) as? JsonObject ?: return emptyList<SharedDraft>() to null
        // Compatible with files that originally had only one shared draft.
        val entries = (root["drafts"] as? JsonArray)?.toList() ?: listOf(root)
        val drafts = entries.mapNotNull { (it as? JsonObject)?.let(::decodeDraft) }
        val pending = (root["pending"] as? JsonObject)?.let(::decodeDraft)
        drafts to pending
    }.getOrDefault(emptyList<SharedDraft>() to null)

    private fun valid(draft: SharedDraft): Boolean {
        if (!draft.conversationId.matches(ID) || draft.text.length > MAX_TEXT_CHARS) return false
        if (draft.text.isBlank() && draft.attachments.isEmpty()) return false
        if (draft.attachments.size > MAX_ATTACHMENTS) return false
        val seen = mutableSetOf<String>()
        return draft.attachments.all { attachment ->
            if (!seen.add(attachment.fileName)) return@all false
            val file = attachmentFile(attachment.fileName)?.takeIf { it.isFile } ?: return@all false
            attachment.name.isNotBlank() && attachment.name.length <= 240 && attachment.size >= 0 &&
                attachment.size <= MAX_ATTACHMENT_BYTES && file.length() == attachment.size
        }
    }

    companion object {
        // New imports are checked according to the current upper limit; saved drafts are checked according to the highest level (2048 MB) that can be selected in the previous settings, and attachments saved when the previous setting was increased will not be lost.
        private const val MAX_ATTACHMENT_BYTES = 2048L shl 20
        const val MAX_TEXT_CHARS = 100_000
        const val MAX_ATTACHMENTS = 9
        private const val METADATA = "draft.json"
        private val ID = Regex("[A-Za-z0-9_-]{1,80}")
        private val FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,159}")
    }
}
