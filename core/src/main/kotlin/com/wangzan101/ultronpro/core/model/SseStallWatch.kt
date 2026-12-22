package com.wangzan101.ultronpro.core.model

import java.net.SocketTimeoutException

/**
 * The read timeout for streaming replies is based on data, making up for a stall that the socket read timeout cannot handle (see [HttpSupport.stream]).
 * The read timeout of the socket only depends on whether bytes arrive: the server (or gateway on the way) regularly sends SSE comments to keep alive while waiting for the upstream. If bytes keep coming, it will never trigger.
 * Record here the time of the latest `data:` line with content; compare it with other lines (comments, blank lines, event / id / retry, events with blank data) later.
 * If [limitMs] is exceeded, the same exception as the socket read timeout will be reported, and the caller will handle it according to the network timeout (retry, switch to backup).
 * [limitMs] takes twice as much reading time out as it does: the gateway will also survive during model thinking (OpenRouter notes are to keep the client out of time)
 * The inference model that has been thought about for a long time cannot be used through this kind of gateway. When the read timeout is 0 (not set), [limitMs] is also 0 and is not checked.
 * Pure logic: The time is given by [now] (monotone, milliseconds), and is changed to a fixed value in the test.
 */
internal class SseStallWatch(
    readTimeoutMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val limitMs = readTimeoutMs * KEEP_ALIVE_PATIENCE
    private val readTimeoutSec = readTimeoutMs / 1000
    private var lastDataAt = now()

    /** Called after reading a line of `data:` with content. */
    fun onData() {
        lastDataAt = now()
    }

    /** After reading a row that is not data, call: if [limitMs] has been exceeded since the previous row of data, the exception to be thrown will be returned, otherwise null. */
    fun stalled(): SocketTimeoutException? {
        if (limitMs <= 0) return null
        val withoutDataMs = now() - lastDataAt
        if (withoutDataMs < limitMs) return null
        return SocketTimeoutException(
            "no SSE data for ${withoutDataMs / 1000} s (read timeout ${readTimeoutSec} s, keep-alive lines only)",
        )
    }

    private companion object {
        /** Keep-alive rows can wait up to several times the read timeout. */
        const val KEEP_ALIVE_PATIENCE = 2L
    }
}
