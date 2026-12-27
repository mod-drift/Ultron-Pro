package com.wangzan101.ultronpro.core.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Connection for a request is still in use: When the other party (or Tailscale, adb forwarding it) abandons the call or closes the connection, [awaitGone] returns.
 * Only call that requires a long wait ([awaitGone] starts watching only the first time it is called), and regular requests don't require an extra thread. Requests forwarded through the gateway have no connections to tag and are null.
 */
class ConnectionWatch(private val begin: (ConnectionWatch) -> Unit) {
    private val gone = CompletableDeferred<Unit>()
    private val started = AtomicBoolean(false)

    val isGone: Boolean get() = gone.isCompleted

    suspend fun awaitGone() {
        if (started.compareAndSet(false, true)) begin(this)
        gone.await()
    }

    fun markGone() {
        gone.complete(Unit)
    }
}
