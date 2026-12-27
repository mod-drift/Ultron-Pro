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
    /** Keep-alive front-end service for long connections; press it to stop when closing ULTRON-PRO after importing a backup. */
    val service: Class<out Service>
    /** Can tasks in this channel automatically turn on the screen and unlock (you must also turn on "Mobile Operation › Turn on screen and unlock" and press [canUnlock] to identify the person). */
    val remoteUnlock: Boolean get() = false
    /** When actually unlocking, check every time: the current binding, owner and private chat thread must match. */
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /**
     * Can this side allow ULTRON-PRO to use the mobile phone and the owner's data (memory, data card, skills...) to do things? The owner of the private chat can always;
     * When other people in the group are @ULTRON-PRO and the owner has not turned on "Others can also use mobile phones", they can't. In that round, they will only chat (see RunSpec.guest).
     */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    /** Whether the person who sent this message is the owner: it is always the same in private chats; in the group, you can check whether the speaker is the bound person. */
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    /** Start the keepalive service when it is bound and opened. */
    fun ensureRunning()
    /** The keep-alive service is called every time it is started: if it is bound and opened, it will start (or continue) monitoring and return true, otherwise it will return false to stop the service. */
    fun sync(): Boolean
    /** The user's receiving switch ("off" on the settings page, notifications). Stop monitoring and stop services when turned off. */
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
 * Registration form for all remote channels in the app (`UltronProApp.channels`). To add a new channel, just add one line to the registration office.
 * Searching for the transceiver interface by channel ID, asking if it can be unlocked, pulling it up when starting up, and stopping it when shutting down are all traversed here, no longer hard-coded one by one.
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /**
     * When this channel can be remotely unlocked, it returns the judgment of reviewing a peer's authorization; for channels that do not support unlocking or do not recognize it, return null.
     * I will not read the authorization from any channel.
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** Each channel pulls up independently; one mistake does not block the ones behind it. */
    fun ensureRunning() = all.forEach { runCatching { it.runtime.ensureRunning() } }

    /** After importing the backup, shut down ULTRON-PRO: stop monitoring each channel, and then stop its front-end service. */
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }
}

/**
 * Channel keep-alive services are unified from here. Android 12+ does not allow the background to start the foreground service, and an exception will be thrown:
 * The catch here is handed over to [onFailure] (the channel changes the status to failure accordingly) to prevent exceptions from appearing on the startup or settings page.
 */
fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
