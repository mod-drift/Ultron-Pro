package com.wangzan101.ultronpro.discord

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.channel.ChannelGroupMentions
import com.wangzan101.ultronpro.channel.ChannelInbox
import com.wangzan101.ultronpro.channel.ChannelPlaceholders
import com.wangzan101.ultronpro.channel.PendingChannelMessage
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.cap.discord.DiscordApi
import com.wangzan101.ultronpro.core.cap.discord.DiscordMessage
import com.wangzan101.ultronpro.core.run.ChannelPairing
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelInputSink
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.SendOutcome
import com.wangzan101.ultronpro.core.run.sendOutcomeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Discord bot channel: private messages only accepted from the owner; Only @ULTRON-PRO messages are received in the server channel, and the group chat switch must be toggled to receive ([[DiscordStore.groups]).
 * The submission rules (question number, stop, image not accepted) use the shared [ChannelInbox], which is the same as WeChat and Telegram.
 */
class DiscordChannel(
    private val api: DiscordApi,
    private val store: DiscordStore,
    private val images: DiscordImages,
    private val imageDownloadLimit: () -> Long,
    private val imageFailureText: () -> String,
    activeAsk: (String) -> Delivery.Ask? = { null },
    reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {

    override val id: String = ID
    override val supportsImages: Boolean = true
    override val confirms: Boolean = false
    @Volatile private var sink: ChannelInputSink? = null
    private val placeholders = ChannelPlaceholders<String>()
    private val inbox = ChannelInbox(ID, activeAsk) { peer, notice ->
        reportImageFailure?.invoke(peer, notice) ?: send(peer, notice)
    }

    override fun isAlive(peer: ChannelPeer): Boolean = store.accepts(peer)

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
        if (!store.accepts(peer)) return SendOutcome.Failed
        val account = store.current() ?: return SendOutcome.Failed

        return withContext(Dispatchers.IO) {
            try {
                val replyTo = peer.replyReference ?: store.lastSource(peer)
                when (delivery) {
                    is Delivery.Image -> {
                        if (!images.verify(peer, delivery)) {
                            UltronProLog.w(TAG, "Skipping unverified outbound Discord image: ${delivery.uri}")
                            return@withContext SendOutcome.Failed
                        }
                        // Error in local image reading: it must not have been sent.
                        val bytes = try { images.read(peer, delivery) } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            UltronProLog.w(TAG, "Failed to read outbound Discord image", e)
                            return@withContext SendOutcome.Failed
                        }
                        val fileName = delivery.name.ifBlank { delivery.uri.substringAfterLast('/') }.ifBlank { "image.jpg" }
                        // Placed in the same place as the text: the image from that round in the channel also references the @ULTRON-PRO one
                        api.sendPhoto(account.botToken, targetOf(peer), bytes, fileName, replyToMessageId = replyTo)
                    }

                    is Delivery.Progress -> {
                        runCatching { api.sendTyping(account.botToken, targetOf(peer)) }
                        sendText(account, peer, delivery.text, replyTo)
                    }

                    is Delivery.Result -> sendText(account, peer, delivery.text, replyTo)
                    is Delivery.Ask -> sendText(account, peer, delivery.text, replyTo)
                    is Delivery.Notice -> placeholders.sent(delivery, sendText(account, peer, delivery.text, replyTo))
                }
                placeholders.retire(delivery) { api.deleteMessage(account.botToken, targetOf(peer), it) }
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e).also { UltronProLog.w(TAG, "Discord delivery send $it", e) }
            }
        }
    }

    private suspend fun sendText(account: DiscordAccount, peer: ChannelPeer, text: String, replyTo: String?): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        return api.sendMessage(account.botToken, targetOf(peer), body, replyTo)
    }

    /** Send to which Discord channel: return to that server channel in the group round, and return to the private message channel for private chats. */
    private fun targetOf(peer: ChannelPeer): String = peer.group ?: peer.threadId

    /**
     * A message received by the gateway. If reception has not started (not yet registered with the gateway), it is not processed or marked and is left for re-reconnection and re-issue.
     * If there is no @ULTRON-PRO in the server channel or messages that are not allowed to be received by the switch, ignore them directly: no disk placement, no confirmation, no reply.
     */
    suspend fun handleIncoming(message: DiscordMessage) {
        val input = sink ?: return
        if (message.author.bot) return
        val peer: ChannelPeer
        val body: String
        if (message.guildId == null) {
            if (!store.isOwner(message.author.id, message.channelId)) return
            peer = ChannelPeer(ID, message.author.id, message.channelId)
            body = message.content.trim()
        } else {
            val account = store.current() ?: return
            body = ChannelGroupMentions.extractUserIdMention(message.content, account.botUserId) ?: return
            peer = store.groups.peer(ID, message.author.id, message.channelId)?.copy(replyReference = message.id) ?: return
            if (ChannelGroupMentions.isBareMention(body, hasAttachments = message.attachments.isNotEmpty(),
                    quotesMessage = message.referencedMessage != null)) return
        }
        if (!store.accepts(peer) || store.hasMessage(message.id)) return

        val text = composePromptText(message, body)
        val hasImages = message.imageAttachments().isNotEmpty()
        if (ChannelPairing.isPairingCommand(body)) {
            store.acknowledge(message.id)
            return
        }
        store.rememberSource(peer, message.id)

        val askId = inbox.inputAskId(peer.threadId)
        val (unsupported, alsoNotice) = inbox.verdict(text,
            ownImages = message.attachments.any { it.isImage() },
            otherAttachments = message.attachments.any { !it.isImage() },
            quotedImages = message.referencedMessage?.attachments.orEmpty().any { it.isImage() })
        val pending = (if (unsupported) {
            store.journal(message.id, peer, inbox.unsupportedText(), noticeOnly = true)
        } else if (!hasImages) {
            store.journal(
                message.id, peer, text,
                replyToAskId = inbox.textReplyTo(askId, text, quotesMessage = message.referencedMessage != null),
                requireMatchingAsk = false,
            )
        } else {
            try {
                val saved = images.saveIncoming(message, peer, imageDownloadLimit())
                if (saved.isEmpty()) throw IOException("No Discord image could be saved")
                if (askId != null && inbox.inputAskId(peer.threadId) != askId) {
                    // The question was changed during the photo collection process: this is no longer the answer to that question, only a confirmation of acceptance.
                    store.acknowledge(message.id)
                    return
                }
                store.journal(
                    message.id, peer, AttachmentLines.composeBytes(text, saved.map { it.workspacePath to it.bytes }),
                    replyToAskId = askId,
                    requireMatchingAsk = askId != null,
                    alsoNotice = alsoNotice,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                store.journal(message.id, peer, imageFailureText(), noticeOnly = true)
            }
        }) ?: return
        dispatch(pending, input)
    }

    /**
     * After reconnecting, recover the owner messages missed during the offline period: retrieve the private message history after the last one received,
     * Goes through the same entry point as the real-time message ([handleIncoming]), and deduplicates by message number.
     */
    suspend fun catchUp() {
        sink ?: return
        val account = store.current()?.takeIf { it.enabled } ?: return
        val after = store.catchUpCursor() ?: return
        for (message in api.messagesAfter(account.botToken, account.dmChannelId, after)) handleIncoming(message)
    }

    /** After connecting (or reconnecting) the gateway, submit the previously unconfirmed message again. */
    suspend fun replayPending() {
        val input = sink ?: return
        for (pending in store.pending()) {
            if (!store.accepts(pending.peer)) {
                store.acknowledge(pending.messageId)
                continue
            }
            dispatch(pending, input)
        }
    }

    private suspend fun dispatch(pending: PendingChannelMessage, input: ChannelInputSink) =
        inbox.dispatch(pending, input, acknowledge = { store.acknowledge(pending.messageId) })

    /** The [body] in the server channel is the segment after removing @ULTRON-PRO. */
    private fun composePromptText(message: DiscordMessage, body: String = message.content.trim()): String {
        val quoted = message.referencedMessage?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return body
        return if (body.isEmpty()) quoted else "> $quoted\n\n$body"
    }

    companion object {
        const val ID = "discord"
        private const val TAG = "DiscordChannel"
    }
}
