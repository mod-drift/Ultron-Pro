package com.wangzan101.ultronpro.slack

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import com.wangzan101.ultronpro.channel.ChannelGroups
import com.wangzan101.ultronpro.channel.PendingChannelMessage
import com.wangzan101.ultronpro.core.cap.slack.SlackMessage
import com.wangzan101.ultronpro.core.cap.slack.slackTsAfter
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File

@Serializable
data class SlackAccount(
    val botToken: String,
    val appToken: String,
    val botUserId: String,
    val botName: String,
    val teamId: String,
    val teamName: String = "",
    val ownerUserId: String,
    val dmChannelId: String,
    val enabled: Boolean = true,
)

@Serializable
internal data class SlackIncoming(val message: SlackMessage, val askId: String?)

@Serializable
private data class SlackState(
    /** The message column (thread_ts) where the latest user message of each conversation is located: replies are hung under the same column; if they are not in the column, they are empty. */
    val recentThreads: Map<String, String> = emptyMap(),
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledgedMessages: List<String> = emptyList(),
    val incoming: List<SlackIncoming> = emptyList(),
    /** Socket event and history interface are deduplicated according to ts. */
    val seenTs: List<String> = emptyList(),
    /** conversations.history only adds the owner's top-level private messages, and the cursor only follows these messages. */
    val dmHistoryCursor: String? = null,
)

/** Slack account (encrypted) and inbox history (pending + confirmed event id). */
class SlackStore internal constructor(
    private val dir: File,
    private val cipher: KeyCipher,
) {
    constructor(context: Context) : this(File(context.filesDir, "slack"), KeystoreKeyCipher("ultronpro-slack-account"))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val accountFile get() = File(dir, "account.enc")
    private val stateFile get() = File(dir, "state.json")

    private val _account = MutableStateFlow(readAccount())
    val account: StateFlow<SlackAccount?> = _account.asStateFlow()

    private var state = readState()

    init {
        // Unlocking is now managed by the unified switch of "Mobile Operation", and the old single-channel authorization file is no longer used.
        runCatching { File(dir, "unlock.json").delete() }
    }

    /** The switch of @ULTRON-PRO in the group; the owner is the bound user. */
    val groups = ChannelGroups(File(dir, "group_policy.json")) { _account.value?.ownerUserId }

    @Synchronized fun current(): SlackAccount? = _account.value

    /** If you change the owner or application, start over from an empty inbox; rebind the same account to retain unprocessed messages. */
    @Synchronized fun saveAccount(account: SlackAccount) {
        val previous = _account.value
        if (previous == null || previous.ownerUserId != account.ownerUserId || previous.botUserId != account.botUserId) {
            writeState(SlackState())
        }
        dir.mkdirs()
        val raw = json.encodeToString(SlackAccount.serializer(), account).encodeToByteArray()
        AtomicFiles.write(accountFile, cipher.encrypt(raw), durable = true)
        _account.value = account
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        val current = _account.value ?: return
        if (current.enabled != enabled) saveAccount(current.copy(enabled = enabled))
    }

    @Synchronized fun isOwner(userId: String, channelId: String): Boolean {
        val acc = _account.value ?: return false
        return acc.ownerUserId == userId && acc.dmChannelId == channelId
    }

    /** It is bound and open, and it is the owner's private message conversation, or the group chat switch is still open to the party in the group. */
    @Synchronized fun accepts(peer: ChannelPeer): Boolean {
        val acc = _account.value ?: return false
        if (!acc.enabled || peer.channelId != SlackChannel.ID) return false
        return if (peer.group != null) {
            groups.accepts(peer)
        } else {
            isOwner(peer.peerId, peer.threadId)
        }
    }

    /** This only works if the bound owner is in his own private message conversation, not messages in the group. */
    @Synchronized fun canUnlock(peer: ChannelPeer?): Boolean {
        if (peer == null || peer.group != null || !accepts(peer)) return false
        return isOwner(peer.peerId, peer.threadId)
    }

    @Synchronized fun hasMessage(messageId: String): Boolean =
        messageId in state.acknowledgedMessages || state.pending.any { it.messageId == messageId } ||
            state.incoming.any { it.message.eventId == messageId }

    /** Write a snapshot first when receiving an event. After the Socket is confirmed and restarted, downloading and delivery can continue from here. */
    @Synchronized internal fun stage(incoming: SlackIncoming, peer: ChannelPeer, account: SlackAccount): Boolean {
        if (current() != account || !accepts(peer) || hasMessage(incoming.message.eventId)) return false
        val ts = incoming.message.ts
        if (ts.isNotBlank() && ts in state.seenTs) return false
        val seen = if (ts.isBlank()) state.seenTs else (state.seenTs + ts).takeLast(MAX_ACKNOWLEDGED_MESSAGES)
        val previous = state.dmHistoryCursor
        val dmCursor = if (peer.group == null && (incoming.message.threadTs == null || incoming.message.threadTs == ts) && ts.isNotBlank() &&
            (previous == null || slackTsAfter(ts, previous))) ts else previous
        writeState(state.copy(incoming = state.incoming + incoming, seenTs = seen, dmHistoryCursor = dmCursor))
        return true
    }

    /** Offline re-collection starts after this message; when no message has been received (just paired), it is empty and will not be replenished. */
    @Synchronized internal fun catchUpCursor(): String? = state.dmHistoryCursor

    @Synchronized internal fun incoming(): List<SlackIncoming> = state.incoming

    /** At the same time, the original event is replaced by a prepared message, and delivery can be continued when restarting. */
    @Synchronized internal fun prepare(incoming: SlackIncoming, pending: PendingChannelMessage, account: SlackAccount): Boolean {
        if (current() != account || !accepts(pending.peer) || incoming !in state.incoming) return false
        val key = peerKey(pending.peer)
        // Replies in the channel are hung in the message bar of the @ULTRON-PRO message and do not refresh the screen.
        val threadTs = incoming.message.threadTs ?: incoming.message.ts.takeIf { pending.peer.group != null && it.isNotBlank() }
        val threads = if (threadTs.isNullOrBlank()) state.recentThreads - key else state.recentThreads + (key to threadTs)
        writeState(state.copy(incoming = state.incoming - incoming, pending = state.pending + pending, recentThreads = threads))
        return true
    }

    @Synchronized fun lastThread(peer: ChannelPeer): String? = state.recentThreads[peerKey(peer)]

    @Synchronized fun pending(): List<PendingChannelMessage> = state.pending

    @Synchronized internal fun discard(incoming: SlackIncoming, account: SlackAccount) {
        if (current() == account && incoming in state.incoming) acknowledge(incoming.message.eventId)
    }

    @Synchronized fun acknowledge(messageId: String) {
        if (messageId in state.acknowledgedMessages && state.pending.none { it.messageId == messageId } &&
            state.incoming.none { it.message.eventId == messageId }
        ) return
        writeState(
            state.copy(
                pending = state.pending.filterNot { it.messageId == messageId },
                incoming = state.incoming.filterNot { it.message.eventId == messageId },
                acknowledgedMessages = (state.acknowledgedMessages.filterNot { it == messageId } + messageId)
                    .takeLast(MAX_ACKNOWLEDGED_MESSAGES),
            ),
        )
    }

    @Synchronized fun clear() {
        accountFile.delete()
        stateFile.delete()
        state = SlackState()
        _account.value = null
    }

    private fun readAccount(): SlackAccount? = runCatching {
        if (!accountFile.isFile) return@runCatching null
        json.decodeFromString(SlackAccount.serializer(), cipher.decrypt(accountFile.readBytes()).decodeToString())
    }.onFailure { UltronProLog.w(TAG, "Failed to read slack account", it) }.getOrNull()

    private fun readState(): SlackState = runCatching {
        if (!stateFile.isFile) return@runCatching SlackState()
        val raw = json.parseToJsonElement(stateFile.readText()).jsonObject
        val saved = json.decodeFromJsonElement(SlackState.serializer(), raw)
        if ("dmHistoryCursor" in raw) return@runCatching saved
        val dm = saved.incoming.map { it.message }.filter {
            it.channelId == _account.value?.dmChannelId && (it.threadTs == null || it.threadTs == it.ts) && it.ts.isNotBlank()
        }.map { it.ts }.reduceOrNull { a, b -> if (slackTsAfter(b, a)) b else a }
        // The ts that have been processed in the old ledger have no source of storage, and the original starting point for supplementary collection will be used to avoid replaying historical tasks.
        saved.copy(dmHistoryCursor = dm ?: saved.seenTs.reduceOrNull { a, b -> if (slackTsAfter(b, a)) b else a })
    }.getOrElse { SlackState() }

    private fun writeState(next: SlackState) {
        dir.mkdirs()
        AtomicFiles.write(stateFile, json.encodeToString(SlackState.serializer(), next), durable = true)
        state = next
    }

    private fun peerKey(peer: ChannelPeer) = "${peer.peerId}:${peer.threadId}"

    companion object {
        private const val TAG = "SlackStore"
        internal const val MAX_ACKNOWLEDGED_MESSAGES = 512
    }
}
