package com.wangzan101.ultronpro.channel

import android.content.Context
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerPort
import com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerResult
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.run.Outbox
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * The time when each channel owner last sent a message is only used to select "which channel to send when no channel is specified": the most recently active bound channel is ranked first.
 * Note it in SharedPreferences. If it is lost, it will just return the registration order to the default channel.
 */
object ChannelActivity {
    private const val PREFS = "channel_activity"

    fun touch(context: Context, channelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(channelId, System.currentTimeMillis()).apply()
    }

    fun lastActive(context: Context): Map<String, Long> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}

/** The channel targets that the machine owner can currently receive messages from are arranged from nearest to farthest according to [lastActive] (the ones that are not recorded are listed in the order of registration). */
fun RemoteChannels.ownerTargets(lastActive: Map<String, Long>): List<ChannelPeer> =
    all.mapIndexedNotNull { index, entry ->
        runCatching { entry.runtime.ownerDeliveryPeer() }.getOrNull()?.let { Triple(it, lastActive[entry.id] ?: Long.MIN_VALUE, index) }
    }.sortedWith(compareByDescending<Triple<ChannelPeer, Long, Int>> { it.second }.thenBy { it.third }).map { it.first }

/**
 * The exit for the host result push: snapshot available target during construction, re-read comparison when sending - it will be judged if the binding is changed, deactivated or the thread fails during the operation.
 * Not available and not sent even once. Delivery experience [Outbox]: The same text will only be sent once for the same run, and the ending will not be automatically re-sent.
 */
class AndroidChannelOwnerPort internal constructor(
    private val targets: () -> List<ChannelPeer>,
    private val channelFor: (String) -> Channel?,
    private val outbox: Outbox,
    private val runKey: String,
) : ChannelOwnerPort {
    constructor(app: UltronProApp, runKey: String) : this(
        { app.channels.ownerTargets(ChannelActivity.lastActive(app)) }, app.channels::channelFor, app.outbox, runKey,
    )

    private val expected: List<ChannelPeer> = targets()

    override fun channels(): List<String> = expected.map { it.channelId }

    override suspend fun send(text: String, channel: String?): ChannelOwnerResult {
        val peer = if (channel == null) expected.firstOrNull() else expected.firstOrNull { it.channelId == channel }
        if (peer == null) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                if (channel == null) "No messaging chat is bound to the owner; nothing was sent."
                else "The owner has no bound $channel chat; nothing was sent. Bound: ${channels().joinToString().ifEmpty { "none" }}.")
        }
        val sink = channelFor(peer.channelId)
        if (sink == null || peer !in targets()) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                "The ${peer.channelId} binding changed or was paused during this run; nothing was sent.")
        }
        val id = "owner-send:$runKey:${sha256(peer.channelId + peer.threadId + text)}"
        val record = outbox.deliver(sink, peer, Delivery.Result(id, peer.threadId, text))
        return when (record.state) {
            DeliveryState.Delivered -> ChannelOwnerResult(ChannelOwnerResult.Status.Delivered, "Sent via ${peer.channelId}.")
            DeliveryState.Uncertain -> ChannelOwnerResult(ChannelOwnerResult.Status.Uncertain,
                "The message was handed to ${peer.channelId} but delivery was not confirmed; it was not resent.")
            else -> ChannelOwnerResult(ChannelOwnerResult.Status.Failed,
                "The ${peer.channelId} channel did not accept the message.")
        }
    }
}

/**
 * Active push without model (regular reminder, call summary): Send to [preferred] (when still available) or default channel; the owner has bound the channel to send;
 * If it is not bound, nothing will be done, and local notifications will remain the same. The same [key] is sent only once.
 */
fun pushToOwnerChannel(context: Context, key: String, text: String, preferred: ChannelPeer? = null) {
    val app = context.applicationContext as UltronProApp
    app.appScope.launch {
        runCatching {
            val peer = app.ownerNoticePeer(preferred) ?: return@launch
            app.channels.sendOwnerNotice(app.outbox, key, text, peer)
        }
    }
}

internal fun UltronProApp.ownerNoticePeer(preferred: ChannelPeer?): ChannelPeer? {
    val targets = channels.ownerTargets(ChannelActivity.lastActive(this))
    return preferred?.let { p -> targets.firstOrNull { it.channelId == p.channelId } } ?: targets.firstOrNull()
}

internal suspend fun RemoteChannels.sendOwnerNotice(outbox: Outbox, key: String, text: String, peer: ChannelPeer): DeliveryState {
    val runtime = runtimeFor(peer.channelId) ?: return DeliveryState.Failed
    if (runtime.ownerDeliveryPeer() != peer) return DeliveryState.Failed
    return outbox.deliver(runtime.channel, peer, Delivery.Notice("owner-push:$key:${peer.channelId}", peer.threadId, text)).state
}

private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
