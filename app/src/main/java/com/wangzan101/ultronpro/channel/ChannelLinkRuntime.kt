package com.wangzan101.ultronpro.channel

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.Intent
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.MemoryOwnerIdentity
import com.wangzan101.ultronpro.core.run.OwnerIdentity
import com.wangzan101.ultronpro.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/** The reconnection wait after a connection error: doubled from 1 second, and the four channels are uniformly capped [MAX_MS]; reconnection will be calculated from the beginning. */
class ChannelBackoff(private val initialMs: Long = 1_000L, private val maxMs: Long = MAX_MS) {
    private var next = initialMs
    fun reset() { next = initialMs }
    fun nextDelay(): Long = next.also { next = min(next * 2, maxMs) }

    companion object {
        const val MAX_MS = 30_000L
    }
}

/**
 * Common runtime for remote channel long connection (long polling or WebSocket): registration gateway, start and stop of keepalive service, network switching reconnection,
 * Error avoidance, certificate invalidation and "re-binding required", and connection status are all here. The four channels only hand over their respective "run a round of sessions".
 *
 * - [runSession]: Run for one round. Long polling is an update; WebSocket is an entire session, and the server returns normally when requesting reconnection.
 * When connected (or successful this round), adjust `connected()`. Throw an exception and reconnect after failure; when [isRevoked] is true, stop and wait for rebinding.
 * - [sessionRestartMs]: How long to wait before reconnecting after the session ends normally (for WebSocket, long polling is 0).
 */
abstract class ChannelLinkRuntime(protected val context: Context) : ChannelRuntime {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    protected val owners = MemoryOwnerIdentity()
    protected val app get() = context.applicationContext as UltronProApp
    /** The identity recognized by the gateway: see the bound owner for private chat; see the group chat switch for the round in the group (see [ChannelGroups]). */
    private val identity = object : OwnerIdentity {
        override fun isOwner(peer: ChannelPeer) =
            if (peer.group != null) groups?.accepts(peer) == true else owners.isOwner(peer)
    }
    private val taskGateway by lazy { channelTaskGateway(context, identity) { channel } }

    /** The switch and identity determination of @ULTRON-PRO in group chat and server channels; channels that do not support group chat are null. */
    protected open val groups: ChannelGroups? = null

    /** Group chat switch; channels that do not support group chat are always turned off. */
    val groupPolicy: StateFlow<ChannelGroupPolicy> by lazy { groups?.policy ?: MutableStateFlow(ChannelGroupPolicy()).asStateFlow() }

    override fun allowsPhoneTasks(peer: ChannelPeer): Boolean = groups?.allowsPhoneTasks(peer) ?: (peer.group == null)

    override fun isOwnerSender(peer: ChannelPeer): Boolean = groups?.isOwner(peer) ?: (peer.group == null)

    /**
     * Change the group chat switch. Reconnect when there is a change in whether or not to receive group messages: Discord's gateway intent and Slack's @ event are determined when the connection is made.
     * Only the listening session is reconnected, and the user's receiving switch does not move.
     */
    fun setGroupPolicy(policy: ChannelGroupPolicy) {
        val groups = groups ?: return
        val wasListening = groups.policy.value.allowGroupMentions
        groups.set(policy)
        if (groups.policy.value.allowGroupMentions != wasListening) restartMonitor()
    }

    private var registration: AutoCloseable? = null
    private var monitor: Job? = null
    private val network = ChannelNetworkWatch(context) { restartMonitor() }
    private val mutableState by lazy {
        MutableStateFlow<ChannelConnectionState>(
            if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding,
        )
    }
    val state: StateFlow<ChannelConnectionState> by lazy { mutableState.asStateFlow() }

    protected abstract val tag: String
    protected open val sessionRestartMs: Long = 0L

    /** There is a bound account. */
    protected abstract fun isBound(): Boolean
    /** is bound and the user has turned on receiving. */
    protected abstract fun isEnabled(): Boolean
    protected abstract fun saveEnabled(enabled: Boolean)
    /** The peer that has bound the master, registers the master identity with the gateway. */
    protected abstract fun ownerPeer(): ChannelPeer?
    /** Default: When bound and receiving is turned on, the private message sent to the owner is [ownerPeer]. The session should be covered by the channel of the separate thread. */
    override fun ownerDeliveryPeer(): ChannelPeer? = if (isBound() && isEnabled()) ownerPeer() else null
    /** Clear the binding (called when unbinding). */
    protected abstract fun clearBinding()
    protected abstract suspend fun runSession(connected: () -> Unit)
    protected abstract fun isRevoked(e: Exception): Boolean
    protected open suspend fun onSessionFailure(e: Exception) {}
    protected open fun failureMessage(e: Exception): String = e.message ?: e::class.simpleName.orEmpty()
    /** Each time (re)starts monitoring the pre-tuning, the channel clears the previous round of continuation status here. */
    protected open fun onMonitorStart() {}

    /** The question "The task is waiting" is used for the channel's receiving rules. */
    protected fun activeAsk(threadId: String): Delivery.Ask? = app.taskState.asking(threadId)?.activeAsk

    /** The receiving rule should return a prompt to the owner to go to the outbox, which is the same retry path as the task result. */
    protected suspend fun reportNotice(peer: ChannelPeer, notice: Delivery.Notice) {
        app.outbox.deliver(channel, peer, notice)
    }

    protected fun setState(value: ChannelConnectionState) { mutableState.value = value }

    @Synchronized override fun sync(): Boolean {
        if (!isBound() || !isEnabled()) {
            setState(if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding)
            return false
        }
        if (registration == null) {
            ownerPeer()?.let(owners::bind)
            registration = taskGateway.start(channel)
        }
        network.start()
        if (monitor?.isActive != true) launchMonitor()
        return true
    }

    @Synchronized override fun stop() {
        network.stop()
        monitor?.cancel()
        monitor = null
        registration?.close()
        registration = null
        // When the certificate expired, it was changed to "requires rebinding"; the service was subsequently destroyed and transferred here. Do not cover it back to "closed"
        setState(if (!isBound() || state.value == ChannelConnectionState.NeedsBinding)
            ChannelConnectionState.NeedsBinding else ChannelConnectionState.Off)
    }

    @Synchronized override fun ensureRunning() {
        if (!isBound() || !isEnabled()) return
        // If it’s already connected, don’t pull it again: you’ll come here every time you go back to the front desk, so don’t put the connected status back to “Connecting.”
        if (monitor?.isActive == true && registration != null) return
        context.startChannelService(service) { setState(ChannelConnectionState.Failed(it.message ?: it::class.simpleName.orEmpty())) }
    }

    override fun setEnabled(enabled: Boolean) {
        saveEnabled(enabled)
        if (enabled) ensureRunning() else {
            stop()
            context.stopService(Intent(context, service))
        }
    }

    open fun unbind() {
        stop()
        ownerPeer()?.let(owners::unbind)
        clearBinding()
        groups?.clear()
        context.stopService(Intent(context, service))
        setState(ChannelConnectionState.NeedsBinding)
    }

    /** If the network is changed or the account is changed: if it is monitoring, the current connection will be lost and the connection will be reconnected immediately. */
    @Synchronized protected fun restartMonitor() {
        if (!isEnabled() || monitor?.isActive != true) return
        monitor?.cancel()
        launchMonitor()
    }

    private fun launchMonitor() {
        setState(ChannelConnectionState.Connecting)
        onMonitorStart()
        monitor = scope.launch { monitorLoop() }
    }

    private suspend fun monitorLoop() {
        val backoff = ChannelBackoff()
        while (currentCoroutineContext().isActive && isEnabled()) {
            try {
                runSession {
                    setState(ChannelConnectionState.Connected)
                    backoff.reset()
                }
                if (sessionRestartMs > 0) {
                    setState(ChannelConnectionState.Connecting)
                    delay(sessionRestartMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isRevoked(e)) {
                    // The voucher was revoked and invalidated: Trying again will not help. Turn off reception, change to "requires rebinding", and stop the keep-alive service
                    UltronProLog.w(tag, "Credentials rejected: ${e.message}")
                    saveEnabled(false)
                    setState(ChannelConnectionState.NeedsBinding)
                    context.stopService(Intent(context, service))
                    return
                }
                UltronProLog.w(tag, "Connection failed", e)
                onSessionFailure(e)
                setState(ChannelConnectionState.Failed(failureMessage(e)))
                delay(backoff.nextDelay())
            }
        }
    }
}
