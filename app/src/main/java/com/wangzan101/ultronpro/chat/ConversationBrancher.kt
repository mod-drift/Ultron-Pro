package com.wangzan101.ultronpro.chat

import android.content.Context
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.util.UUID

/** The result of copying the branch workspace: [skipped] is the confiscated items (symbolic links, out-of-bounds paths, unconventional files); when [truncated] is true, there is a directory that exceeds the upper limit, and no file in that directory is copied. */
data class BranchCopyResult(
    val copied: Int,
    val skipped: Int = 0,
    /** When the upper limit is exceeded, copying is aborted. */
    val truncated: Boolean = false,
    val missingHistoryFiles: List<String> = emptyList(),
)

/** When asked again, the results of each requested attachment in this replication. */
enum class RetryAttachmentStatus { COPIED, MISSING, OVER_LIMIT, FAILED }

data class RetryAttachmentResult(val path: String, val status: RetryAttachmentStatus, val sizeBytes: Long? = null)

/** When branching, the workspace of the source conversation is copied (user attachments inbox/ and generated audio, images, videos out/audio, out/images, out/video); Phase 2 is injected by the conversation view. */
interface BranchWorkspace {
    /**
     * Copy the inbox/ of the source conversation workspace and the generated audio, pictures, and videos (out/audio, out/images, out/video); create the target workspace if it does not exist.
     * The four directories are copied separately, and [maxBytes] are counted separately; directories that do not have the source and directories that have failed to be copied are not counted and do not affect other directories; the return value is the total of the results of the other directories.
     * If the source and target are the same workspace, the source workspace/sandbox is unavailable, and there are no results in the four directories, null is returned; the existing directories of the target are not overwritten, and each record is skipped = 1.
     */
    suspend fun copyInbox(
        sourceId: String,
        targetId: String,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): BranchCopyResult?

    /** Copy the inbox once and return the results of each sandbox path in the order entered; only the files actually submitted this time are COPIED. */
    suspend fun copyInboxForRetry(
        sourceId: String,
        targetId: String,
        paths: List<String>,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): List<RetryAttachmentResult> = paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.FAILED) }

    /** Checks whether the file in the destination workspace is still safe to read before sending. COPIED means currently readable. */
    suspend fun checkInboxAttachments(targetId: String, paths: List<String>): List<RetryAttachmentResult> =
        paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.FAILED) }

    companion object {
        /** Default byte limit for branching (each directory counts as one copy) and re-asking (total amount copied at one time). */
        const val DEFAULT_MAX_BYTES = 200L * 1024 * 1024
    }
}

/** Implementation on mobile phone: both workspaces are in files/sandbox/, take the same tree lock when copying, and are mutually exclusive with reset and task-shared workspaces. */
class AndroidBranchWorkspace(
    private val dirs: SandboxDirs,
    private val resolveWorkspace: (String) -> WorkspaceKey = WorkspaceKey::Conversation,
) : BranchWorkspace {
    constructor(context: Context) : this(SandboxDirs(context), WorkspaceResolver.resolver(context))

    override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? =
        dirs.tree.shared {
            withContext(Dispatchers.IO) {
                val src = resolveWorkspace(sourceId)
                val dst = resolveWorkspace(targetId)
                if (src == dst) return@withContext null
                val srcDir = dirs.workspace(src)
                val dstDir = dirs.workspace(dst)
                // The four directories are copied separately: the one with no source or the copy failed returns null, which does not affect the other ones.
                val results = listOfNotNull(
                    copyInboxTree(srcDir, dstDir, maxBytes),
                    copyGeneratedAudioTree(srcDir, dstDir, maxBytes),
                    copyGeneratedImagesTree(srcDir, dstDir, maxBytes),
                    copyGeneratedVideoTree(srcDir, dstDir, maxBytes),
                )
                if (results.isEmpty()) return@withContext null
                BranchCopyResult(
                    copied = results.sumOf { it.copied },
                    skipped = results.sumOf { it.skipped },
                    truncated = results.any { it.truncated },
                )
            }
        }

    override suspend fun copyInboxForRetry(
        sourceId: String, targetId: String, paths: List<String>, maxBytes: Long,
    ): List<RetryAttachmentResult> = dirs.tree.shared {
        withContext(Dispatchers.IO) {
            val src = resolveWorkspace(sourceId)
            val dst = resolveWorkspace(targetId)
            if (src == dst) return@withContext checkRetryAttachments(dirs.workspace(dst), paths, dirs.gate)
            val context = currentCoroutineContext()
            copyRetryAttachments(dirs.workspace(src), dirs.workspace(dst), paths, maxBytes, dirs.gate) { context.ensureActive() }
        }
    }

    override suspend fun checkInboxAttachments(targetId: String, paths: List<String>): List<RetryAttachmentResult> =
        dirs.tree.shared { withContext(Dispatchers.IO) { checkRetryAttachments(dirs.workspace(resolveWorkspace(targetId)), paths, dirs.gate) } }

    /**
     * Copy all files in the source workspace inbox/, the rules and upper limit are the same as [copyInboxForRetry]; return the results of each file (sorted by name in the same directory).
     * No copying is done when the source and destination are the same workspace, only checking that these files are now readable and not readable.
     */
    suspend fun copyWholeInbox(
        sourceId: String,
        targetId: String,
        maxBytes: Long = BranchWorkspace.DEFAULT_MAX_BYTES,
    ): List<RetryAttachmentResult> = dirs.tree.shared {
        withContext(Dispatchers.IO) {
            val src = resolveWorkspace(sourceId)
            val dst = resolveWorkspace(targetId)
            val context = currentCoroutineContext()
            val paths = inboxPaths(dirs.workspace(src)) { context.ensureActive() }
            if (src == dst) return@withContext checkRetryAttachments(dirs.workspace(dst), paths, dirs.gate)
            copyRetryAttachments(dirs.workspace(src), dirs.workspace(dst), paths, maxBytes, dirs.gate) { context.ensureActive() }
        }
    }
}

private const val INBOX = "inbox"
private const val INBOX_PREFIX = "${SandboxPaths.WORKSPACE}/inbox/"

private fun retryRelative(path: String): String? {
    if (!path.startsWith(INBOX_PREFIX)) return null
    val parts = path.removePrefix(INBOX_PREFIX).split('/')
    if (parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it || '\u0000' in it }) return null
    return "inbox/" + parts.joinToString("/")
}

private fun failureStatus(e: Exception): RetryAttachmentStatus =
    if (e is SandboxError && e.code == WorkspaceFileGate.FILE_NOT_FOUND) RetryAttachmentStatus.MISSING
    else RetryAttachmentStatus.FAILED

internal fun checkRetryAttachments(workspace: File, paths: List<String>, gate: WorkspaceFileGate): List<RetryAttachmentResult> =
    paths.map { path ->
        val rel = retryRelative(path)
        if (rel == null) RetryAttachmentResult(path, RetryAttachmentStatus.FAILED)
        else try {
            gate.openRead(workspace, rel).use { RetryAttachmentResult(path, RetryAttachmentStatus.COPIED, it.currentSize()) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            RetryAttachmentResult(path, failureStatus(e))
        }
    }

/** The sandbox paths of all ordinary files under [workspace]/inbox, sorted by name in the same directory; do not follow symbolic links. */
private fun inboxPaths(workspace: File, ensureActive: () -> Unit): List<String> {
    val all = mutableListOf<String>()
    fun collect(dir: File, prefix: String) {
        ensureActive()
        if (Files.isSymbolicLink(dir.toPath())) return
        for (child in dir.listFiles().orEmpty().sortedBy { it.name }) {
            if (Files.isSymbolicLink(child.toPath())) continue
            val path = "$prefix${child.name}"
            if (child.isDirectory) collect(child, "$path/")
            else if (child.isFile && retryRelative(path) != null) all.add(path)
        }
    }
    collect(File(workspace, INBOX), INBOX_PREFIX)
    return all
}

/** The requested items are copied first, and then the remaining historical attachments are copied; each target file is submitted independently, and if it fails, only the file created this time is deleted. */
internal fun copyRetryAttachments(
    source: File, target: File, paths: List<String>, maxBytes: Long, gate: WorkspaceFileGate,
    ensureActive: () -> Unit = {},
): List<RetryAttachmentResult> {
    val requested = paths.distinct()
    val all = LinkedHashSet(requested)
    all.addAll(inboxPaths(source, ensureActive))
    var remaining = maxBytes.coerceAtLeast(0)
    val results = mutableMapOf<String, RetryAttachmentResult>()
    for (path in all) {
        ensureActive()
        val rel = retryRelative(path)
        if (rel == null) {
            results[path] = RetryAttachmentResult(path, RetryAttachmentStatus.FAILED)
            continue
        }
        var sourceOpened = false
        try {
            gate.openRead(source, rel).use { input ->
                sourceOpened = true
                if (input.currentSize() > remaining) {
                    results[path] = RetryAttachmentResult(path, RetryAttachmentStatus.OVER_LIMIT)
                } else {
                    if (!target.isDirectory && !target.mkdirs()) throw IOException("cannot create target workspace")
                    gate.createNew(target, rel).use { output ->
                        try {
                            var written = 0L
                            val buffer = ByteArray(64 * 1024)
                            val stream = input.input()
                            while (true) {
                                ensureActive()
                                val n = stream.read(buffer)
                                if (n < 0) break
                                if (n.toLong() > remaining - written) throw RetryLimitException()
                                output.write(if (n == buffer.size) buffer else buffer.copyOf(n))
                                written += n
                            }
                            remaining -= written
                            results[path] = RetryAttachmentResult(path, RetryAttachmentStatus.COPIED, written)
                        } catch (e: Throwable) {
                            output.delete()
                            throw e
                        }
                    }
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: RetryLimitException) {
            results[path] = RetryAttachmentResult(path, RetryAttachmentStatus.OVER_LIMIT)
        } catch (e: Exception) {
            results[path] = RetryAttachmentResult(path, if (sourceOpened) RetryAttachmentStatus.FAILED else failureStatus(e))
        }
    }
    return paths.map { results.getValue(it) }
}

private class RetryLimitException : IOException()

/**
 * Copy [source]/inbox to [target]/inbox: only ordinary files will be collected, and symbolic links will not be followed. The paths must still be in their respective directories after normalization;
 * First copy to target/.inbox-tmp-<uuid>, and then change the name after everything is successful. If it exceeds [maxBytes], abort, delete the temporary directory, and return
 * `BranchCopyResult(copied = 0, truncated = true)`, leaving no semi-finished products.
 * If the source does not have an inbox, return null; if the target already has an inbox and does not overwrite it, return `BranchCopyResult(copied = 0, skipped = 1)`;
 * Also returns null if an error occurs during copying. Without taking the tree lock, the mobile phone can adjust it inside the lock.
 */
internal fun copyInboxTree(source: File, target: File, maxBytes: Long): BranchCopyResult? =
    copyTree(source, target, INBOX, maxBytes, ".inbox-tmp-")

/** When branching, bring the images generated in this round with you: copy [source]/out/images to [target]/out/images (the rules are the same as inbox). */
internal fun copyGeneratedImagesTree(source: File, target: File, maxBytes: Long): BranchCopyResult? =
    copyTree(source, target, "out/images", maxBytes, ".images-tmp-")

private fun copyTree(source: File, target: File, sub: String, maxBytes: Long, tmpPrefix: String): BranchCopyResult? {
    val sourceDir = File(source, sub)
    if (!sourceDir.isDirectory || Files.isSymbolicLink(sourceDir.toPath())) return null
    val sourceRoot = sourceDir.canonicalFile.toPath()
    if (!target.isDirectory && !target.mkdirs()) return null
    val dest = File(target, sub)
    if (dest.exists() || Files.isSymbolicLink(dest.toPath())) return BranchCopyResult(copied = 0, skipped = 1)
    // The workspace of the new branch has not been out/ yet. If it is not created first, the final name change will fail.
    dest.parentFile?.let { mkdirs(it.toPath()) }
    val tmp = File(target, "$tmpPrefix${UUID.randomUUID()}")
    if (!tmp.mkdirs()) return null
    val tmpRoot = tmp.canonicalFile.toPath()
    var copied = 0
    var skipped = 0
    var bytes = 0L
    var truncated = false

    fun walk(dir: File, rel: Path) {
        val children = dir.listFiles() ?: throw IOException("cannot list: $dir")
        for (child in children.sortedBy { it.name }) {
            if (truncated) return
            if (Files.isSymbolicLink(child.toPath())) {
                skipped++
                continue
            }
            val real = child.canonicalFile.toPath()
            if (!real.startsWith(sourceRoot)) {
                skipped++
                continue
            }
            val dst = tmpRoot.resolve(rel.resolve(child.name)).normalize()
            if (!dst.startsWith(tmpRoot)) {
                skipped++
                continue
            }
            when {
                child.isDirectory -> {
                    mkdirs(dst)
                    walk(child, rel.resolve(child.name))
                }
                child.isFile -> {
                    val written = copyFile(child, dst, maxBytes - bytes)
                    if (written == null) {
                        truncated = true
                        return
                    }
                    bytes += written
                    copied++
                }
                // Pipes, sockets and other things that do not exist in user attachments are not copied
                else -> skipped++
            }
        }
    }

    try {
        walk(sourceDir, Paths.get(""))
    } catch (e: Exception) {
        tmp.deleteRecursively()
        return null
    }
    if (truncated) {
        tmp.deleteRecursively()
        return BranchCopyResult(copied = 0, truncated = true)
    }
    if (!tmp.renameTo(dest)) {
        tmp.deleteRecursively()
        return null
    }
    return BranchCopyResult(copied, skipped)
}

internal fun copyGeneratedAudioTree(source: File, target: File, maxBytes: Long): BranchCopyResult? =
    copyTree(source, target, "out/audio", maxBytes, ".audio-tmp-")

internal fun copyGeneratedVideoTree(source: File, target: File, maxBytes: Long): BranchCopyResult? =
    copyTree(source, target, "out/video", maxBytes, ".video-tmp-")

/** Copy an ordinary file, and write at most [max] bytes; if it exceeds, return null (the temporary directory will be deleted entirely by the caller). */
private fun copyFile(source: File, dest: Path, max: Long): Long? {
    dest.parent?.let(::mkdirs)
    var total = 0L
    Files.newInputStream(source.toPath()).use { input ->
        Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > max) return null
                output.write(buf, 0, n)
            }
        }
    }
    return total
}

private fun mkdirs(path: Path) {
    val f = path.toFile()
    if (!f.isDirectory && !f.mkdirs()) throw IOException("cannot create directory: $path")
}
