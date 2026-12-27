package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.wangzan101.ultronpro.core.workspace.GatedFile
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX_WORKSPACE_MAX_BYTES
import com.wangzan101.ultronpro.core.cap.sandbox.ShareRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * A batch of files appended in: [added] is (sandbox path, size), [rejected] is the name of the forfeited file (too large or unreadable).
 * [discard] Delete this batch of newly created copies: Call when the message is not sent at the end (draft remains, user will resend it).
 */
data class ImportResult(
    val added: List<Pair<String, Long>>,
    val rejected: List<String>,
    val failures: List<AttachmentFailure> = rejected.map { AttachmentFailure(it, AttachmentFailureReason.IO_ERROR) },
    val discard: suspend () -> Unit = {},
)

data class AttachmentFailure(val name: String, val reason: AttachmentFailureReason)

enum class AttachmentFailureReason { TOO_LARGE, LOW_DEVICE_SPACE, WORKSPACE_LIMIT, IO_ERROR }

/** Single file and workspace storage limits; After file transfer in the settings, the caller injects the data, and by default, it matches the historical write death value. */
data class AttachmentLimits(
    val maxFileBytes: Long = Attachments.MAX_BYTES,
    val workspaceMaxBytes: Long = SANDBOX_WORKSPACE_MAX_BYTES,
) {
    companion object { val DEFAULT = AttachmentLimits() }
}

/** Files attached by users in chats: copied into the current conversation workspace inbox/, sandbox in /workspace/inbox/. */
object Attachments {
    const val MAX_BYTES = 200L shl 20
    const val MIN_FREE = 500L shl 20
    private const val CHECK_EVERY = 16L shl 20
    private const val MAX_NAME = 120
    private const val TAG = "UltronProAttachments"

    /** Remove path separators, control characters, and formatting characters, keep Chinese characters and spaces, and do not exceed 120 characters; When nothing remains, it is called attachment. */
    fun safeName(display: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < display.length) {
            val cp = display.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code || ShareRules.hiddenChar(cp)) continue
            sb.appendCodePoint(cp)
        }
        val name = sb.toString().trim().trimStart('.')
        // File systems calculate length by bytes: a Chinese name of 120 characters may exceed 255 bytes; Retain the extension when truncating
        return ShareRules.fitName(name.ifEmpty { "attachment" }, maxChars = MAX_NAME)
    }

    /** There is no "." in the name. Add the extension [ext], recognized by type; Returns as is if an extension already exists or [ext] is empty. */
    fun withExtension(name: String, ext: String?): String = if ('.' in name || ext.isNullOrBlank()) name else "$name.$ext"

    /**
     * The type provided by the provider that can specify what the file is (remove parameters, convert to lowercase); No "/", with wildcards,
     * Or null when using application/octet-stream. Use the same rules as the shared attachment (SharedDraftImporter).
     */
    fun specificType(mime: String?): String? =
        mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') && '*' !in it && it != "application/octet-stream" }

    /** The extension corresponding to the type of content address (jpg for image/jpeg); Null when type is not read or recognized. */
    fun typeExtension(context: Context, uri: Uri): String? =
        specificType(runCatching { context.contentResolver.getType(uri) }.getOrNull())?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }

    /** If a file with the same name already exists, add the ...... "(2)" and "(3)", leaving the extension at the end. */
    fun numbered(name: String, n: Int): String = WorkspaceFileGate.numbered(name, n)

    /**
     * Copy to inbox/ under [workspace], and if the name has no extension, fill in by type (see [[withExtension]); Each file ≤ [AttachmentLimits.maxFileBytes] (delete exceeding the limit and mark rejected).
     * Check the space once before each file starts (and every 16 MB during copying): phone available space is less than 500 MB, or workspace exceeds [AttachmentLimits.workspaceMaxBytes] and will not be accepted.
     * After [gate] creating a new one in inbox/ (without overriding, verified by handle): inbox cannot be written even if the sandbox commands are replaced with links; If any documents are rejected, clean up the newly created copies of the batch by handle.
     * When all are accepted, the resulting [ImportResult.discard] can be deleted before the message is sent.
     */
    suspend fun importInto(
        context: Context, uris: List<Uri>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        freeBytes: () -> Long = { workspace.usableSpace }, workspaceBytes: () -> Long = { 0L },
        limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult = tree.shared { withContext(Dispatchers.IO) { // Write to files/sandbox/: and reset to mutually exclusive
        val sources = uris.asSequence().map { uri ->
            val display = displayName(context, uri) ?: uri.lastPathSegment ?: "attachment"
            val base = withExtension(safeName(display), typeExtension(context, uri))
            base to {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open attachment")
            }
        }
        val result = importBatch(workspace, gate, sources, freeBytes, workspaceBytes, limits, logFailure = { base, e ->
            UltronProLog.w(TAG, "Attachment import failed for \"$base\" (${e.javaClass.simpleName}: ${e.message})")
        })
        result.copy(discard = { tree.shared { withContext(Dispatchers.IO) { result.discard() } } })
    } }

    private fun roomFailure(freeBytes: () -> Long, workspaceBytes: () -> Long, limits: AttachmentLimits): AttachmentFailureReason? = when {
        freeBytes() < MIN_FREE -> AttachmentFailureReason.LOW_DEVICE_SPACE
        workspaceBytes() > limits.workspaceMaxBytes -> AttachmentFailureReason.WORKSPACE_LIMIT
        else -> null
    }

    internal suspend fun importOne(
        workspace: File, gate: WorkspaceFileGate, base: String,
        freeBytes: () -> Long, workspaceBytes: () -> Long, open: () -> InputStream,
        onCopied: (Pair<String, Long>) -> Unit = {},
        logFailure: (Exception) -> Unit = {}, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult = importBatch(
        workspace, gate, sequenceOf(base to open), freeBytes, workspaceBytes, limits,
        onCopied = onCopied, logFailure = { _, error -> logFailure(error) },
    )

    internal suspend fun importBatch(
        workspace: File, gate: WorkspaceFileGate, sources: Sequence<Pair<String, () -> InputStream>>,
        freeBytes: () -> Long, workspaceBytes: () -> Long, limits: AttachmentLimits,
        onCopied: (Pair<String, Long>) -> Unit = {},
        logFailure: (String, Exception) -> Unit = { _, _ -> },
    ): ImportResult {
        val created = mutableListOf<GatedFile>()
        var keep = false
        try {
            val added = mutableListOf<Pair<String, Long>>()
            val failures = mutableListOf<AttachmentFailure>()
            for ((base, open) in sources) {
                currentCoroutineContext().ensureActive()
                try {
                    val room = { roomFailure(freeBytes, workspaceBytes, limits) }
                    room()?.let { throw AttachmentLimitException(it) }
                    val file = copyOne(workspace, gate, base, room, open, limits.maxFileBytes) { error -> logFailure(base, error) }
                    created += file
                    added += file.entry()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logFailure(base, e)
                    val reason = (e as? AttachmentLimitException)?.reason ?: AttachmentFailureReason.IO_ERROR
                    failures += AttachmentFailure(base, reason)
                }
            }
            if (failures.isNotEmpty()) return ImportResult(emptyList(), failures.map { it.name }, failures)
            currentCoroutineContext().ensureActive()
            added.forEach(onCopied)
            keep = true
            val names = created.map { it.name }
            return ImportResult(added, emptyList(), discard = {
                for (name in names) {
                    try { gate.delete(workspace, "$INBOX/$name") } catch (e: Exception) { logFailure(name, e) }
                }
            })
        } finally {
            for (file in created) {
                if (!keep) file.discard { error -> logFailure(file.name, error) }
                file.close()
            }
        }
    }

    private class AttachmentLimitException(val reason: AttachmentFailureReason) : IOException("Attachment storage limit reached: $reason")

    /** Keep the exact handles until the phone accepts the task, so a failed batch leaves no partial input. */
    suspend fun <T> withTaskFiles(
        sources: List<Pair<String, File>>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        room: () -> Boolean, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
        launch: (List<Pair<String, Long>>) -> T,
    ): T = tree.shared {
        val created = mutableListOf<GatedFile>()
        try {
            for ((name, source) in sources) {
                if (!room()) throw IOException("Not enough space for task attachments")
                created += copyOne(workspace, gate, safeName(name), { if (room()) null else AttachmentFailureReason.IO_ERROR }, { source.inputStream() }, limits.maxFileBytes)
            }
            launch(created.map { it.entry() })
        } catch (e: Throwable) {
            created.forEach { it.delete() }
            throw e
        } finally { created.forEach { it.close() } }
    }

    private suspend fun copyOne(
        workspace: File, gate: WorkspaceFileGate, base: String, room: () -> AttachmentFailureReason?,
        open: () -> InputStream, maxFileBytes: Long = MAX_BYTES, logCleanupFailure: (Exception) -> Unit = {},
    ): GatedFile {
        val (_, g) = gate.createNumbered(workspace, INBOX, base, max = 1000)
        var size = 0L
        try {
            open().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val r = input.read(buf)
                    if (r < 0) break
                    size += r
                    if (size > maxFileBytes) throw AttachmentLimitException(AttachmentFailureReason.TOO_LARGE)
                    if (size % CHECK_EVERY < r) room()?.let { throw AttachmentLimitException(it) }
                    g.write(if (r == buf.size) buf else buf.copyOf(r))
                }
            }
            return g
        } catch (e: Throwable) {
            try { g.discard(logCleanupFailure) } finally { g.close() }
            throw e
        }
    }

    private fun GatedFile.discard(logFailure: (Exception) -> Unit) {
        try { delete() } catch (e: Exception) { logFailure(e) }
    }

    private fun GatedFile.entry() = "${SandboxPaths.WORKSPACE}/$INBOX/$name" to currentSize()

    private const val INBOX = "inbox"

    private fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
}
