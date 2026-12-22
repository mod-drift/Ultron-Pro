package com.wangzan101.ultronpro.cap.phone.setup

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The time limit that can be pushed back: [lengthMs] starting from the last [extend]. [PairingCoordinator] Use it to determine how long it will take to watch the pairing.
 * The user has been recalculating since then every time he returns to the match (dot "go to wireless debug" and leave from the one-step guide page).
 */
internal class SlidingDeadline(private val lengthMs: Long, private val now: () -> Long) {
    @Volatile private var until = 0L

    fun extend() {
        until = now() + lengthMs
    }

    /** Wait for [job] to finish; the time limit can be pushed back while waiting. It is true if it is completed, and it is false if the time limit comes first. */
    suspend fun await(job: Job): Boolean {
        while (true) {
            val left = until - now()
            if (left <= 0) return false
            if (withTimeoutOrNull(left) { job.join() } != null) return true
        }
    }
}
