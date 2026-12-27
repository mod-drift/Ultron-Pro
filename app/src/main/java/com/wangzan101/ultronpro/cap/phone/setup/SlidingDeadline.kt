package com.wangzan101.ultronpro.cap.phone.setup

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Time limit for pushing backward: counting from the last [extend] [lengthMs]. [PairingCoordinator] Use it to see how long the pairing lasts,
 * Every time the user returns to pairing (clicking "Go to wireless debugging" or leaving the guide page where they stopped at the pairing step), the count is reset from that point.
 */
internal class SlidingDeadline(private val lengthMs: Long, private val now: () -> Long) {
    @Volatile private var until = 0L

    fun extend() {
        until = now() + lengthMs
    }

    /** Wait until [job] finish; When waiting, the time limit can be postponed. Completion is true, and the time limit is false. */
    suspend fun await(job: Job): Boolean {
        while (true) {
            val left = until - now()
            if (left <= 0) return false
            if (withTimeoutOrNull(left) { job.join() } != null) return true
        }
    }
}
