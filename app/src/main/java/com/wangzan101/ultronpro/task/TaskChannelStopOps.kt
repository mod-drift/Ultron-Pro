package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.Outbox
import com.wangzan101.ultronpro.i18n.tr
import kotlinx.coroutines.CancellationException

// Task service: Stop command from the channel owner

/**
 * The channel owner issued a stop command (#861): Stop the running and queued tasks in this channel conversation. Only look at tasks in the same channel and same conversation,
 * Tasks handed over by mobile phones, computers and other conversations will not be touched; tasks waiting for others to handle on mobile phones will be canceled and finished as usual.
 */
internal fun TaskService.stopChannelThread(channelId: String, threadId: String) {
    for (run in center.runs()) {
        val peer = run.channelPeer ?: continue
        if (peer.channelId != channelId || peer.threadId != threadId) continue
        if (center.cancelIfQueued(run)) cancelQueued(run) else run.cancel()
    }
    // The same conversation messages queued behind the stuck task are also removed, otherwise they will continue to run after stopping.
    for (item in center.followUps.pendingFor(threadId)) {
        if (item.channelPeer?.channelId == channelId) center.followUps.cancel(item.id)
    }
}

internal fun ChannelPeer?.sameThread(peer: ChannelPeer) =
    this != null && channelId == peer.channelId && threadId == peer.threadId

/** Reply to the stop command: If there are a few stops, say stopped. If there are no stops, tell the truth. After being reliably delivered to the ledger, the same command will only be answered once, and it will be ignored if it cannot be sent. */
internal suspend fun replyStopped(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, stopped: Int) {
    val text = if (stopped > 0) tr(R.string.channel_stop_reply, stopped) else tr(R.string.channel_stop_none)
    try {
        outbox.deliver(channel, peer, Delivery.Notice("stopped:${peer.channelId}:$messageId", peer.threadId, text))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
