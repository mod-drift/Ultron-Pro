package com.wangzan101.ultronpro.core.model

import java.net.SocketTimeoutException

/**
 * The read timeout of stream replies is calculated based on data, and the socket read timeout is added to a type of stall that cannot be managed (see [HttpSupport.stream]).
 * The socket read timeout depends on whether bytes arrive: the server (or gateway in transit) waits upstream to periodically send SSE comments to keep bytes alive. If bytes keep coming, it will never trigger.
 * Here, record the most recent line with content `data:` moment; Then compare with other lines (comments, blank lines, event / id / retry, events with blank data),
 * If it exceeds [limitMs], both the report and socket read timeout will be reported and handled by the caller according to network timeout (retry, swap for backup).
 * [limitMs] Take double read timeout instead of one: the gateway will stay alive during model thinking (OpenRouter's notes are designed to prevent clients from timeouting),
 * Such gateways cannot be used with long-thought reasoning models. When the readout is 0 (not set), [limitMs] is also 0, so no check.
 * Pure logic: the moment is given by [now] (monotoni, milliseconds), and in testing, it is replaced with a fixed value.
 */
internal class SseStallWatch(
    readTimeoutMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val limitMs = readTimeoutMs * KEEP_ALIVE_PATIENCE
    private val readTimeoutSec = readTimeoutMs / 1000
    private var lastDataAt = now()

    /** Turn after reading a line with content `data:`. */
    fun onData() {
        lastDataAt = now()
    }

    /** Reads a row that is not data: Returns an exception to be thrown if the previous row has exceeded [limitMs]; otherwise, it is null. */
    fun stalled(): SocketTimeoutException? {
        if (limitMs <= 0) return null
        val withoutDataMs = now() - lastDataAt
        if (withoutDataMs < limitMs) return null
        return SocketTimeoutException(
            "no SSE data for ${withoutDataMs / 1000} s (read timeout ${readTimeoutSec} s, keep-alive lines only)",
        )
    }

    private companion object {
        /** The survival line can hold out the wait several times the reading timeout. */
        const val KEEP_ALIVE_PATIENCE = 2L
    }
}
