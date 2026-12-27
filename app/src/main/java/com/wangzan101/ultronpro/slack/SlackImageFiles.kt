package com.wangzan101.ultronpro.slack

import android.content.Context
import com.wangzan101.ultronpro.channel.ChannelImagePolicy
import com.wangzan101.ultronpro.channel.PreparedInboundImage
import com.wangzan101.ultronpro.channel.RemoteImage
import com.wangzan101.ultronpro.channel.SavedChannelImage
import com.wangzan101.ultronpro.channel.StoredRemoteImages
import com.wangzan101.ultronpro.channel.prepareInboundImage
import com.wangzan101.ultronpro.channel.withInboundExtension
import com.wangzan101.ultronpro.core.cap.slack.SlackApi
import com.wangzan101.ultronpro.core.cap.slack.SlackMessage
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import java.io.File
import java.io.InputStream

interface SlackImages {
    suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage>
    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean
    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray
}

typealias SavedSlackImage = SavedChannelImage

/** The picture of Slack is a private file that needs to be downloaded with bot token, and the placement rules are [StoredRemoteImages]. */
class StoredSlackImages(
    private val remote: StoredRemoteImages,
    private val download: suspend (String, String, Long) -> ByteArray,
) : SlackImages {
    constructor(
        tempDir: File,
        workspace: (String) -> File,
        gate: WorkspaceFileGate,
        tree: SandboxTree,
        download: suspend (String, String, Long) -> ByteArray,
        maxDownloadBytes: () -> Long,
        room: (String) -> Boolean,
        openExport: (String) -> InputStream?,
        prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
    ) : this(
        StoredRemoteImages(tempDir, workspace, gate, tree, { _, _ -> error("Slack downloads need a token") },
            maxDownloadBytes, room, openExport, prepare),
        download,
    )

    override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> {
        val images = message.files.filter { it.isImage() }.mapIndexed { index, f ->
            // The prefix is also cleaned and length-limited: the normal Slack file.id is very short, and truncated to 32 characters not only retains the distinction, but also ensures that the entire string is not too long and does not include path separators.
            val prefix = StoredRemoteImages.safeName(f.id.ifBlank { index.toString() }, "file").take(32)
            val clean = StoredRemoteImages.safeName(f.name, "img.jpg")
            // Only the cleaned file name itself is truncated, leaving space for a unique prefix; truncating the entire string will lose the file.id prefix, causing files with the same name to overwrite each other.
            val room = (64 - prefix.length - 1).coerceAtLeast(1)
            val url = f.urlPrivateDownload?.takeIf { it.isNotBlank() } ?: f.urlPrivate.orEmpty()
            RemoteImage(url, f.mimetype, f.name) { ext -> "slack_" + withInboundExtension("${prefix}_${clean.takeLast(room)}", ext) }
        }
        return remote.saveIncoming(images, peer, maxBytes) { url, limit -> download(botToken, url, limit) }
    }

    override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = remote.verify(peer, image)
    override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = remote.read(peer, image)
}

internal fun androidSlackImages(context: Context, api: SlackApi, maxDownloadBytes: () -> Long): SlackImages =
    StoredSlackImages(
        StoredRemoteImages.android(context, "slack-images", { _, _ -> error("Slack downloads need a token") }) {
            ChannelImagePolicy.byteLimit(maxDownloadBytes(), SlackApi.MAX_DOWNLOAD_BYTES)
        },
    ) { token, url, limit -> api.downloadPrivateFile(token, url, limit) }
