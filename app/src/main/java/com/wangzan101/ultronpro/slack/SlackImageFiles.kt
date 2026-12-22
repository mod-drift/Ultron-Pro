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

/** The Slack image is a private file that needs to be downloaded with a bot token. The placement rules are [StoredRemoteImages]. */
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
            // Prefix is also clean and long: normal Slack KK1KT is short, intercepting the 32 character to keep the distinction while ensuring that the whole string is not excessive and does not have a path separator.
            val prefix = StoredRemoteImages.safeName(f.id.ifBlank { index.toString() }, "file").take(32)
            val clean = StoredRemoteImages.safeName(f.name, "img.jpg")
            // Only the name of the document after the cleanup is available and the sole prefix is given a place; the blocking will throw away the file.id prefix, resulting in the same name being overwritten.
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
