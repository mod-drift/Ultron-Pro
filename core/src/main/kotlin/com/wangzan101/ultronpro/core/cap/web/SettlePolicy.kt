package com.wangzan101.ultronpro.core.cap.web

import kotlinx.coroutines.delay

/**
 * How long to wait after a webpage action. Wait until the page is quiet as before ([domQuiet] with old limit [[domCapMs], the page keeps changing, just wait for this limit to be reached, no report);
 * The network is another condition: only when the request sent for this action is still in progress ([networkBusy]) will the auto-start total be added up to [[netCapMs],
 * After the request ends, take another look at the page for the remaining time. The internet is already idle, and when there are no records, it waits just as long.
 * Returns whether the network is quiet within the limit (true when no network is waiting).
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
     * Wait for the main text to stabilize before reading the page (not just quiet pages: lazy loading or batch rendering causes the DOM to be quiet and shifty for a while).
     * Every [intervalMs] the length of the main text is taken, and consecutive [stableIntervals] times is considered stable;
     * If there are still no words, you need to [emptyIntervals] times (the page is usually still loading). Returns false if unstable to [capMs]; Returns false if no sample is obtained.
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
