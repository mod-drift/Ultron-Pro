package com.wangzan101.ultronpro.core.cap.web

import kotlinx.coroutines.delay

/**
 * How long to wait after a web page action. Wait for the page to be quiet and the same as before ([domQuiet] with the old upper limit [domCapMs], if the page keeps changing, wait until the upper limit is reached and do not report);
 * The network is another condition: only wait until the request sent by this action is still in transit ([networkBusy]), and the total number of automatic actions will be at most [netCapMs],
 * After the request ends, take another look at the page for the remaining time to be quiet. When the network is already idle, the wait is just as long as when there is no network recording.
 * Returns whether the network is quiet within the upper limit (true when not waiting for the network).
 */
object SettlePolicy {
    suspend fun settle(
        clock: () -> Long,
        domQuiet: suspend (capMs: Long) -> Boolean,
        networkBusy: () -> Boolean,
        domCapMs: Long,
        netCapMs: Long,
        pollMs: Long,
    ): Boolean {
        val deadline = clock() + netCapMs
        domQuiet(domCapMs)
        if (!networkBusy()) return true
        while (networkBusy()) {
            if (clock() >= deadline) return false
            delay(pollMs)
        }
        val left = deadline - clock()
        if (left > 0) domQuiet(minOf(left, domCapMs))
        return true
    }

    /**
     * Wait until the text is stable before reading the page (not just the page is quiet: during lazy loading and batch rendering, the DOM may be quiet and move for a while).
     * Get the (length, summary) of the text every [intervalMs], and the [stableIntervals] consecutive times will be considered stable as the last time;
     * When there is still no word, [emptyIntervals] times in succession (the page is probably still loading). Returns false if [capMs] is not stable yet; returns false if sample cannot be obtained.
     */
    suspend fun contentStable(
        clock: () -> Long,
        sample: suspend () -> Pair<Int, Int>?,
        intervalMs: Long,
        stableIntervals: Int,
        emptyIntervals: Int,
        capMs: Long,
    ): Boolean {
        val deadline = clock() + capMs
        var last = sample() ?: return false
        var same = 0
        while (true) {
            if (clock() + intervalMs > deadline) return false
            delay(intervalMs)
            val now = sample() ?: return false
            same = if (now == last) same + 1 else 0
            last = now
            if (same >= if (now.first == 0) emptyIntervals else stableIntervals) return true
        }
    }
}
