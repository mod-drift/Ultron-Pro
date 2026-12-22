package com.wangzan101.ultronpro.channel

import android.content.Context
import android.net.Uri
import com.wangzan101.ultronpro.cap.sandbox.AndroidSandbox
import com.wangzan101.ultronpro.cap.sandbox.Attachments
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.min

/**
 * The same set of rules for collecting pictures through the four channels:
 * - **Upper limit**: A message can have a maximum of [MAX_IMAGES] pieces; the single message does not exceed the upper limit of attachments in the settings, and the smaller upper limit of the channel agreement is calculated separately ([byteLimit]).
 * - ** bad image **: Any unreachable, empty, over-ceiling, unsolved, the whole message is not up to task, but simply "the picture is confiscated"
 *   The mission was not quietly thrown out one of them and left behind missing annexes.
 * - **Quote Picture**: When the message itself does not have a picture, but a message with a picture is quoted (replyed), the picture of the referenced message ([withQuoted]) is used;
 *   Platform does not give a graph of the quoted message (Slack message line reply) with only the quoted text.
 */
object ChannelImagePolicy {
    const val MAX_IMAGES = 10

    fun byteLimit(settingBytes: Long, protocolCap: Long): Long = min(settingBytes, protocolCap).coerceAtLeast(1L)

    fun checkCount(count: Int) {
        if (count == 0 || count > MAX_IMAGES) throw IOException("Image count limit exceeded")
    }

    fun checkBytes(bytes: ByteArray, limit: Long) {
        if (bytes.isEmpty() || bytes.size.toLong() > limit) throw IOException("Image is empty or over the size limit")
    }

    fun <T> withQuoted(direct: List<T>, quoted: () -> List<T>): List<T> = direct.ifEmpty(quoted)
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** An inbound image downloaded by URL. [name] gives the workspace file name (the parameter is the processed extension). */
class RemoteImage(
    val url: String,
    val contentType: String?,
    val filename: String,
    val name: (extension: String) -> String,
)

data class SavedChannelImage(
    val workspacePath: String,
    val bytes: Long,
)

/**
 * Placement shared by channels (Discord, Slack) that collect images by URL: Verify by [ChannelImagePolicy] and reduce it to within the model budget.
 * Put the entire batch into the task workspace atomically; the images sent out are read from the workspace inbox or the exported content://.
 */
class StoredRemoteImages(
    private val tempDir: File,
    private val workspace: (String) -> File,
    private val gate: WorkspaceFileGate,
    private val tree: SandboxTree,
    private val download: suspend (String, Long) -> ByteArray,
    private val maxDownloadBytes: () -> Long,
    private val room: (String) -> Boolean,
    private val openExport: (String) -> InputStream?,
    /** Shrunk to within the image budget of read_file (5 MiB) before storage, and the first frame of GIF is taken. */
    private val prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
) {
    /** [fetch]: The download method used in this batch (Slack must bring the current bot token), which is given during construction by default. */
    suspend fun saveIncoming(
        images: List<RemoteImage>,
        peer: ChannelPeer,
        maxBytes: Long,
        fetch: suspend (String, Long) -> ByteArray = download,
    ): List<SavedChannelImage> =
        withContext(Dispatchers.IO) {
            if (images.isEmpty()) return@withContext emptyList()
            ChannelImagePolicy.checkCount(images.size)
            if (!room(peer.threadId)) throw IOException("Not enough space for images")
            val limit = ChannelImagePolicy.byteLimit(maxBytes, maxDownloadBytes())
            val batch = File(tempDir, "receive-${UUID.randomUUID()}")
            if (!batch.mkdirs()) throw IOException("Cannot stage images")
            try {
                val sources = images.mapIndexed { index, image ->
                    currentCoroutineContext().ensureActive()
                    if (image.url.isBlank()) throw IOException("Image has no download URL")
                    val bytes = fetch(image.url, limit)
                    ChannelImagePolicy.checkBytes(bytes, limit)
                    val prepared = prepare(bytes, inboundImageExtension(image.contentType, image.filename))
                    currentCoroutineContext().ensureActive()
                    // The temporary file is named only after a batch number, which is completely isolated from the original ID / filename character and length, avoiding overlaying or overlaying the same name.
                    // The name of the workspace is given to the withTaskFiles number.
                    image.name(prepared.extension) to File(batch, "img_$index").apply { writeBytes(prepared.bytes) }
                }
                val taskContext = currentCoroutineContext()
                Attachments.withTaskFiles(sources, workspace(peer.threadId), gate, tree, { room(peer.threadId) }) { stored ->
                    taskContext.ensureActive()
                    stored.map { (path, size) -> SavedChannelImage(path, size) }
                }
            } finally {
                batch.deleteRecursively()
            }
        }

    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean = withContext(Dispatchers.IO) {
        val relative = image.uri.removePrefix("/workspace/").trimStart('/')
        if (relative.startsWith("inbox/")) {
            val root = workspace(peer.threadId)
            return@withContext runCatching {
                gate.openRead(root, relative, under = "inbox").use { file ->
                    val bytes = file.read(0, file.size.toInt())
                    file.size == image.size && (image.sha256 == null || sha256Hex(bytes).equals(image.sha256, ignoreCase = true))
                }
            }.getOrDefault(false)
        }
        // The content:// image exported by TaskService
        image.uri.startsWith("content://") && image.size > 0L
    }

    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray = withContext(Dispatchers.IO) {
        if (image.uri.startsWith("content://")) {
            return@withContext openExport(image.uri)?.use { it.readBytes() }
                ?: throw IOException("Cannot read exported image: ${image.uri}")
        }
        val relative = image.uri.removePrefix("/workspace/").trimStart('/')
        gate.openRead(workspace(peer.threadId), relative, under = "inbox").use { file ->
            file.read(0, file.size.toInt())
        }
    }

    companion object {
        /** Only keep safe characters in the file name and remove the leading dot; use [fallback] if it is empty. */
        fun safeName(raw: String, fallback: String): String =
            raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').ifBlank { fallback }

        fun android(
            context: Context,
            cacheDir: String,
            download: suspend (String, Long) -> ByteArray,
            maxDownloadBytes: () -> Long,
        ): StoredRemoteImages {
            val dirs = SandboxDirs(context)
            val sandbox = AndroidSandbox(context, SandboxState.get(context))
            return StoredRemoteImages(
                tempDir = File(context.cacheDir, cacheDir),
                workspace = { thread -> dirs.workspace(WorkspaceResolver.resolveFor(context, thread)) },
                gate = dirs.gate,
                tree = dirs.tree,
                download = download,
                maxDownloadBytes = maxDownloadBytes,
                room = { thread -> sandbox.hasRoom(WorkspaceResolver.resolveFor(context, thread)) },
                openExport = { uri -> context.contentResolver.openInputStream(Uri.parse(uri)) },
            )
        }
    }
}
