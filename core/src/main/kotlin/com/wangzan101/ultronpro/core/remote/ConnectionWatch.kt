package com.wangzan101.ultronpro.core.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether the connection requested is still there: [awaitGone] returns when the other party (or Tailscale or adb forwarded for it) gives up the call and closes the connection.
 * Only long-awaited calls are watched ([awaitGone] starts watching when it is called for the first time). Ordinary requests do not cost one more thread. The request forwarded through the gateway has no connection to track, so it is null.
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
