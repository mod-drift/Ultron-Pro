package com.wangzan101.ultronpro.discord

import android.content.Context
import com.wangzan101.ultronpro.channel.ChannelImagePolicy
import com.wangzan101.ultronpro.channel.PreparedInboundImage
import com.wangzan101.ultronpro.channel.RemoteImage
import com.wangzan101.ultronpro.channel.SavedChannelImage
import com.wangzan101.ultronpro.channel.StoredRemoteImages
import com.wangzan101.ultronpro.channel.prepareInboundImage
import com.wangzan101.ultronpro.channel.withInboundExtension
import com.wangzan101.ultronpro.core.cap.discord.DiscordApi
import com.wangzan101.ultronpro.core.cap.discord.DiscordAttachment
import com.wangzan101.ultronpro.core.cap.discord.DiscordMessage
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import java.io.File
import java.io.InputStream

interface DiscordImages {
    suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage>
    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean
    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray
}

typealias SavedDiscordImage = SavedChannelImage

/** The picture of the message; when a message with a picture is quoted without a picture, the picture of the referenced message ([ChannelImagePolicy.withQuoted]) is used. */
fun DiscordMessage.imageAttachments(): List<DiscordAttachment> =
    ChannelImagePolicy.withQuoted(attachments.filter { it.isImage() }) {
        referencedMessage?.attachments.orEmpty().filter { it.isImage() }
    }

/** Discord images are downloaded according to the attachment URL, and the placement rules are [StoredRemoteImages]. */
class StoredDiscordImages(private val remote: StoredRemoteImages) : DiscordImages {
    constructor(
        tempDir: File,
        workspace: (String) -> File,
        gate: WorkspaceFileGate,
        tree: SandboxTree,
        download: suspend (String, Long) -> ByteArray,
        maxDownloadBytes: () -> Long,
        room: (String) -> Boolean,
        openExport: (String) -> InputStream?,
        prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
    ) : this(StoredRemoteImages(tempDir, workspace, gate, tree, download, maxDownloadBytes, room, openExport, prepare))

    override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> {
        // Message ID is used to distinguish between messages: remove characters such as path separator and limit the length to avoid placing a path or excessive length behind the filename.
        val prefix = "discord_${StoredRemoteImages.safeName(message.id, "unknown").take(32)}_"
        val images = message.imageAttachments().mapIndexed { index, att ->
            val file = StoredRemoteImages.safeName(att.filename, "img_$index.jpg").takeLast(64)
            RemoteImage(att.url.ifBlank { att.proxyUrl.orEmpty() }, att.contentType, att.filename) { ext ->
                prefix + withInboundExtension(file, ext)
            }
        }
        return remote.saveIncoming(images, peer, maxBytes)
    }

    override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = remote.verify(peer, image)
    override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = remote.read(peer, image)
}

internal fun androidDiscordImages(context: Context, api: DiscordApi, maxDownloadBytes: () -> Long): DiscordImages =
    StoredDiscordImages(
        StoredRemoteImages.android(context, "discord-images", { url, limit -> api.downloadAttachment(url, limit) }) {
            ChannelImagePolicy.byteLimit(maxDownloadBytes(), DiscordApi.MAX_DOWNLOAD_BYTES)
        },
    )
