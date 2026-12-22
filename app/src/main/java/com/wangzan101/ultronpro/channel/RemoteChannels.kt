package com.wangzan101.ultronpro.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.ChannelPeer

/**
 * The running time of a remote channel (WeChat, Telegram...) in the app: transceiver interface, front-end service for keeping alive, whether it can be remotely unlocked, started and stopped.
 * Each channel manages binding, long polling and connection status by itself; task services, unlocking determination, startup recovery and shutdown can only be found through [RemoteChannels].
 */
interface ChannelRuntime {
    val channel: Channel
    /** Channel name (string resource), used for prompt copywriting. */
    val titleRes: Int
    /** Keep-alive front-end service for long connections; press it to stop when closing ULTRON-PRO after importing backup. */
    val service: Class<out Service>
    /** The task of this channel is automatically to unlock the lock (and to open the "cell phone operation, twilight screen and unlock" and press [canUnlock] to identify). */
    val remoteUnlock: Boolean get() = false
    /** Review each time when actually unlocking: the current binding, owner and private chat thread must be consistent. */
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /**
     * This way, can ULTRON-PRO use mobile phones and master information (memory, information cards, skills...)
     * The other people in the group, @ULTRON-PRO, can't do it without the owner opening "others can use their cell phone" and the one round of chat.
     */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    /** Whether the person who sent this message is the owner: always in private chat; in the group, check whether the speaker is the bound person. */
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    /** Pull up the keepalive service when it is bound and opened. */
    fun ensureRunning()
    /** The keep-alive service is called every time it is started: if it is bound and opened, it will start (or continue) monitoring and return true, otherwise it will return false to stop the service. */
    fun sync(): Boolean
    /** The user's receiving switch (set pages, "Close" on the notification). */
    fun setEnabled(enabled: Boolean)
    /** Stop monitoring and remove gateway registration; do not change user bindings and switches. */
    fun stop()
    /** The target that is actively sent to the owner (push results, reminders, call summaries); it is null when it is not bound, not opened, or cannot be sent yet. */
    fun ownerDeliveryPeer(): ChannelPeer? = null
}

/** An item in the registration form. Runtime creation on demand: Only checking the ID will not create runtimes for other channels. */
class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

/**
 * Registration list of all remote channels in the app (`UltronProApp.channels`). To add a new channel, just add one line to the registration office.
 * Find the transceiver interface according to the channel ID, ask whether it can be unlocked, pull up when starting, stop when closing, all are traversed here, no longer hard-coded one by one.
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /**
     * This channel, when it can de-lock remotely, returns to a decision that it reviews a peer mandate; does not support a channel that either unlocks or does not know it backs to null, which is a very important source of information for the people who are not aware of the location
     * Nor will it read the authorization from any channel.
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** Each channel is pulled up independently; if one error occurs, the following ones will not be blocked. */
    fun ensureRunning() = all.forEach { runCatching { it.runtime.ensureRunning() } }

    /** Close ULTRON-PRO after importing backup: stop monitoring each channel, and then stop its front-end service. */
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }
}

/**
 * Channel keep-alive services are unified from here. Android 12+ does not allow the background to start the foreground service, and an exception will be thrown:
 * The catch here is handed over to [onFailure] (the channel changes the status to failure accordingly) to prevent exceptions from reaching the startup or settings page.
 */
fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
