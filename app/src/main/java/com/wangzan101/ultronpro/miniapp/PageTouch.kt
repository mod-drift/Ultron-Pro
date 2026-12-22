package com.wangzan101.ultronpro.miniapp

import android.os.SystemClock
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import java.util.concurrent.atomic.AtomicLong

/**
 * A small application page with a "user just clicked" record (design §6: ask_ultronpro is a delivery in the user's presence).
 * Only natives can not reach or build pages 's scripts when they receive real touch, confirmation keys, and [touched] (see MiniAppActivity) clicks.
 * [takeTouch] When you click in [WINDOW_MS], you will take it away and return true: a click will only release one dispatch; expired ones will also be cleared.
 * The time is in milliseconds since boot ([now]). Changing the system time will not affect it.
 */
class PageTouch(private val now: () -> Long = SystemClock::uptimeMillis) : PageCaller {
    private val last = AtomicLong(NONE)

    fun touched() {
        last.set(now())
    }

    override fun takeTouch(): Boolean {
        val at = last.getAndSet(NONE)
        return at != NONE && now() - at in 0..WINDOW_MS
    }

    companion object {
        /** The number of times after point presses a page-started pie is a user-point: button clicking is usually a bridge in a few dozen milliseconds, giving a spare amount to slow-tracking phones. */
        const val WINDOW_MS = 2_000L
        private const val NONE = Long.MIN_VALUE
    }
}
