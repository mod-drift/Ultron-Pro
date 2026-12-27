package com.wangzan101.ultronpro.telegram

import android.util.Log
import com.wangzan101.ultronpro.channel.ChannelGroupMentions
import com.wangzan101.ultronpro.channel.ChannelInbox
import com.wangzan101.ultronpro.channel.ChannelPlaceholders
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.cap.telegram.TelegramAccount
import com.wangzan101.ultronpro.core.cap.telegram.TelegramApi
import com.wangzan101.ultronpro.core.cap.telegram.TelegramMessage
import com.wangzan101.ultronpro.core.cap.telegram.TelegramUpdate
import com.wangzan101.ultronpro.core.run.ChannelPairing
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelInputSink
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.SendOutcome
import com.wangzan101.ultronpro.core.run.sendOutcomeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Telegram Bot API channel adapter implementing [Channel]. Private chats accept only the paired owner;
 * groups accept messages that @mention (or reply to) the bot when the group switches allow it
 * ([TelegramStore.groups]). Supports image send/receive + quoted replies, and delegates routing
 * and task execution to the shared [com.wangzan101.ultronpro.core.run.ChannelGateway].
 */
class TelegramChannel(
    private val store: TelegramStore,
    private val api: TelegramApi,
    private val activeAsk: (String) -> Delivery.Ask? = { null },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    private val imageFiles: TelegramImageFiles? = null,
    private val imageFailureText: () -> String = { "The images could not be received. No task was started. Please resend fewer or smaller images." },
    private val reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {
    override val id = ID
    override val confirms = false
    override val supportsImages = true
    @Volatile private var sink: ChannelInputSink? = null
    private val pollLock = Mutex()
    private val placeholders = ChannelPlaceholders<Long>()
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
        if (peer.channelId != id || !isAlive(peer)) return SendOutcome.Failed
        val account = store.account() ?: return SendOutcome.Failed
        if (delivery is Delivery.Image) return sendImage(account, peer, delivery)
        val text = when (delivery) {
            is Delivery.Ask -> delivery.text
            is Delivery.Result -> delivery.text
            is Delivery.Notice -> delivery.text
            is Delivery.Progress -> delivery.text
            is Delivery.Image -> error("handled above")
        }
        return withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            val outcome = try {
                if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
                val chat = chatOf(peer, account)
                if (delivery is Delivery.Progress) {
                    runCatching { api.sendChatAction(account.botToken, chat, "typing") }
                }
                val sentId = api.sendMessage(account.botToken, chat, text)
                placeholders.sent(delivery, sentId)
                placeholders.retire(delivery) { api.deleteMessage(account.botToken, chat, it) }
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e)
            }
            log("${delivery::class.simpleName} send $outcome in ${(System.nanoTime() - started) / 1_000_000} ms")
            outcome
        }
    }

    private suspend fun sendImage(account: TelegramAccount, peer: ChannelPeer, delivery: Delivery.Image): SendOutcome =
        withContext(Dispatchers.IO) {
            val files = imageFiles ?: return@withContext SendOutcome.Failed
            val bytes = try {
                if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
                files.read(delivery)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext SendOutcome.Failed
            }
            if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
            try {
                api.sendPhoto(account.botToken, chatOf(peer, account), bytes, "ultronpro-image.png")
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e)
            }
        }

    suspend fun pollOnce(
        timeoutSeconds: Int = TelegramApi.DEFAULT_POLL_TIMEOUT_SEC,
    ): List<TelegramUpdate>? = pollLock.withLock {
        val input = sink ?: return@withLock null
        val account = store.account()?.takeIf { store.enabled() } ?: return@withLock null
        store.pending().forEach { pending ->
            if (!current(account, input)) return@withLock null
            if (!store.accepts(pending.peer, account)) {
                // Group chat switch is off, this side no longer accepts: just like Discord or Slack, confirm discard. Keep it, and every roundup will lead to early leave here, and you won't even get private messages
                store.acknowledge(pending.messageId, account)
                return@forEach
            }
            dispatchPending(pending, account, input)
        }
        val buffered = store.bufferedAlbumUpdates()
        val updates = receiveUpdates(account, input, buffered.isNotEmpty(), timeoutSeconds) ?: return@withLock null
        if (store.account() != account || sink !== input || !store.enabled()) return@withLock null

        // When the page is full, the following album messages may be blocked by pagination. Normal messages on the same page are handled as usual, while the album section is left for the next page.
        val pageFull = updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE
        val ready = if (pageFull) updates.filterNot { isAlbumUpdate(it) }
            else (buffered + updates).distinctBy { it.updateId }
        val deferred = if (pageFull) (buffered + updates.filter { isAlbumUpdate(it) }).distinctBy { it.updateId }
            else emptyList()
        val albums = mutableMapOf<Pair<Long, String>, MutableList<TelegramMessage>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId ?: continue
            albums.getOrPut(message.chat.id to groupId) { mutableListOf() } += message
        }
        val processedAlbums = mutableSetOf<Pair<Long, String>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId
            val parts = if (groupId == null) {
                listOf(message)
            } else {
                // A few photos in a single album are several messages, and when combined, they are treated as one piece
                val key = message.chat.id to groupId
                if (!processedAlbums.add(key)) continue
                albums.getValue(key).sortedBy { it.messageId }
            }
            if (!processIncoming(parts, account, input)) return@withLock null
        }
        val nextOffset = updates.maxOfOrNull { it.updateId + 1 } ?: store.offset()
        if (current(account, input)) store.savePoll(nextOffset, deferred, account)
        updates
    }

    /**
     * When there is an album, leave a little arrival time for subsequent images; ordinary messages may be interspersed between them.
     * After the page is full, the caller saves the progress first, then pulls it from the next offset.
     */
    private suspend fun receiveUpdates(
        account: TelegramAccount,
        input: ChannelInputSink,
        hasBufferedAlbum: Boolean,
        timeoutSeconds: Int,
    ): List<TelegramUpdate>? {
        val offset = store.offset()
        val timeout = if (hasBufferedAlbum) minOf(timeoutSeconds, 1) else timeoutSeconds
        var updates = api.getUpdatesCancellable(account.botToken, offset, timeout)
        if (!current(account, input)) return null
        if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        if (!hasBufferedAlbum && updates.none { isAlbumUpdate(it) }) return updates
        repeat(ALBUM_SETTLE_ROUNDS) {
            delay(ALBUM_SETTLE_MS)
            if (!current(account, input)) return null
            // Retake with the same offset: don't pre-confirm updates that haven't been assigned to the task; resend them back with update_id to remove duplicates
            val more = api.getUpdatesCancellable(account.botToken, offset, timeout)
            if (!current(account, input)) return null
            val known = updates.mapTo(mutableSetOf()) { it.updateId }
            val fresh = more.filter { known.add(it.updateId) }
            if (fresh.isEmpty()) return updates
            updates = updates + fresh
            if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        }
        return updates
    }

    /** Just check if it's an album; Whether to accept is determined uniformly by [processIncoming]; no separate set of admission rules is written here. */
    private fun isAlbumUpdate(update: TelegramUpdate): Boolean = update.message?.mediaGroupId != null

    /**
     * A single message, or a single album ([parts] refers to several entries in the same album): the entire group only registers one item, assigns only one task.
 * When the group mixes in unavailable (videos, files), each of those few only registers one prompt, and the photo continues as usual.
     * Returning false means the reception status has changed, and this round will not be processed further (incoming updates are not confirmed and reserved for next update).
     */
    private suspend fun processIncoming(
        parts: List<TelegramMessage>,
        account: TelegramAccount,
        input: ChannelInputSink,
    ): Boolean {
        val first = parts.first()
        val sender = first.from ?: return true
        if (sender.isBot) return true
        val userText = parts.firstNotNullOfOrNull { part -> part.userText().takeIf { it.isNotBlank() } }.orEmpty()
        val quotedText = parts.firstNotNullOfOrNull { part ->
            part.replyToMessage?.userText()?.takeIf { it.isNotBlank() }
        }
        val quotesMessage = parts.any { it.replyToMessage != null }
        val peer: ChannelPeer
        val body: String
        when (first.chat.type) {
            "private" -> {
                if (sender.id != account.ownerUserId) return true
                peer = store.messagePeer(account) ?: return false
                body = userText
            }
            "group", "supergroup" -> {
                // Only recognize @ULTRON-PRO or reply to ULTRON-PRO messages in the group; No other news is placed on the plate or replied
                body = ChannelGroupMentions.extractTelegramGroupText(userText, account.botUsername,
                    isReplyToBot = parts.any { it.replyToMessage?.from?.id == account.botId }) ?: return true
                if (ChannelGroupMentions.isBareMention(body,
                        hasAttachments = parts.any { directImageOf(it) != null || it.hasNonImageAttachment() },
                        quotesMessage = quotesMessage)) return true
                peer = store.groups.peer(ID, sender.id.toString(), first.chat.id.toString()) ?: return true
            }
            else -> return true
        }

        val rawText = composePromptText(body, quotedText)
        val askId = inbox.inputAskId(peer.threadId)
        val directImages = parts.mapNotNull { directImageOf(it) }
        // The same album can be mixed with photos and videos. When there are photos in the group, those without pictures and with other attachments are not involved in judging whether they can be accepted
        // (Otherwise, a single video would make the entire photo set unsupported), and each would reply with a prompt; Combine the photo and the entire set of captions (written on any line) as usual to create a task
        val unsupportedParts = if (directImages.isEmpty()) emptyList() else
            parts.filter { directImageOf(it) == null && it.hasNonImageAttachment() }
        val kept = if (unsupportedParts.isEmpty()) parts else
            parts.filter { directImageOf(it) != null || !it.hasNonImageAttachment() }
        val lead = kept.first()
        val messageId = "tg-${lead.chat.id}-${lead.messageId}"
        if (store.hasMessage(messageId)) return true
        if (!current(account, input)) return false
        val alsoHandled = kept.drop(1).map { "tg-${it.chat.id}-${it.messageId}" }
        for (part in unsupportedParts) {
            val partId = "tg-${part.chat.id}-${part.messageId}"
            if (store.hasMessage(partId)) continue
            store.journal(partId, peer, inbox.unsupportedText(), noticeOnly = true, expectedAccount = account)
            store.pending().firstOrNull { it.messageId == partId }?.let { dispatchPending(it, account, input) }
        }

        val unsupported = inbox.isUnsupported(rawText,
            hasImages = directImages.isNotEmpty(), otherAttachments = kept.any { it.hasNonImageAttachment() })
        val images = if (unsupported) emptyList() else resolveImages(kept, directImages, peer, account)

        if (unsupported) {
            store.journal(
                messageId, peer, inbox.unsupportedText(), noticeOnly = true,
                expectedAccount = account, alsoHandled = alsoHandled,
            )
        } else if (images.isEmpty()) {
            if (rawText.isBlank()) return true
            // Skip bare `/start` pairing echoes once already paired.
            if (ChannelPairing.isStartCommand(rawText)) return true
            val replyTo = inbox.textReplyTo(askId, rawText, quotesMessage = quotesMessage)
            store.journal(
                messageId, peer, rawText, replyTo,
                expectedAccount = account,
                requireMatchingAsk = false,
                sourceImages = emptyList(),
                alsoHandled = alsoHandled,
            )
        } else {
            try {
                val files = imageFiles ?: throw IOException("Image storage unavailable")
                files.receive(account.botToken, peer, images) { stored ->
                    if (!current(account, input)) return@receive false
                    if (askId != null && inbox.inputAskId(peer.threadId) != askId) {
                        store.acknowledge(messageId, account, alsoHandled)
                        return@receive false
                    }
                    val composed = AttachmentLines.composeBytes(rawText, stored.map { it.path to it.bytes })
                    store.journal(
                        messageId, peer, composed, askId,
                        expectedAccount = account,
                        requireMatchingAsk = askId != null,
                        sourceImages = if (directImages.isEmpty()) emptyList() else stored,
                        alsoHandled = alsoHandled,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!current(account, input)) return false
                store.journal(
                    messageId, peer, imageFailureText(), noticeOnly = true,
                    expectedAccount = account, alsoHandled = alsoHandled,
                )
            }
        }
        if (!current(account, input)) return false
        store.pending().firstOrNull { it.messageId == messageId }?.let { dispatchPending(it, account, input) }
        return true
    }

    /** [body] is the section after removing @ULTRON-PRO from the group; When quoting someone else's news, the segment follows after. */
    private fun composePromptText(body: String, quoted: String?): String =
        if (quoted.isNullOrBlank()) body else if (body.isBlank()) quoted else "$body\n\n[Quoted: $quoted]"

    private fun resolveImages(
        parts: List<TelegramMessage>,
        direct: List<TelegramImageSource>,
        peer: ChannelPeer,
        account: TelegramAccount,
    ): List<TelegramImageSource> {
        if (direct.isNotEmpty()) return direct
        val replied = parts.firstNotNullOfOrNull { it.replyToMessage } ?: return emptyList()
        directImageOf(replied)?.let { return listOf(it) }
        val repliedId = "tg-${replied.chat.id}-${replied.messageId}"
        return store.sourceImages(peer, account, repliedId).orEmpty()
    }

    private fun directImageOf(message: TelegramMessage): DownloadTelegramImage? {
        val largest = message.photo?.maxByOrNull { it.width * it.height }
        if (largest != null) return DownloadTelegramImage(largest.fileId, "jpg")
        val doc = message.document ?: return null
        val mime = doc.mimeType.orEmpty().lowercase()
        if (!mime.startsWith("image/")) return null
        val ext = mime.substringAfter("image/").substringBefore(';').ifBlank { "jpg" }
        return DownloadTelegramImage(doc.fileId, if (ext == "jpeg") "jpg" else ext)
    }

    /** That round in the group returned to the group, and the private chat returned to the owner's private chat. */
    private fun chatOf(peer: ChannelPeer, account: TelegramAccount): Long = peer.group?.toLong() ?: account.ownerChatId

    private fun current(account: TelegramAccount, input: ChannelInputSink) =
        store.account() == account && sink === input && store.enabled()

    private suspend fun dispatchPending(pending: PendingTelegramMessage, account: TelegramAccount, input: ChannelInputSink) {
        if (!current(account, input) || !store.accepts(pending.peer, account)) return
        inbox.dispatch(pending, input, acknowledge = { if (current(account, input)) store.acknowledge(pending.messageId, account) })
    }

    companion object {
        const val ID = "telegram"
        private const val TAG = "UltronProTelegram"
        /** Several photos from the album arrived almost simultaneously; wait a bit later to see if there are any left. */
        private const val ALBUM_SETTLE_MS = 500L
        /** At most, review a few more times: if the remaining cards don't come back, don't drag this round out too long. */
        private const val ALBUM_SETTLE_ROUNDS = 3
    }
}
