package com.wangzan101.ultronpro.miniapp

import android.os.SystemClock
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import java.util.concurrent.atomic.AtomicLong

/**
 * A record of "the user just clicked" on a small application page (Design Draft §6: ask_ultronpro is a task assigned when the user is present).
 * [touched] is only called natively when receiving real touches, confirmation keys, and barrier-free clicks (see MiniAppActivity's PageView). The page script cannot touch or create it.
 * [takeTouch] Click within [WINDOW_MS] to take it away and return true: a click will only release one dispatch; expired ones will also be cleared.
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
        /** The dispatch initiated by the page within a short period of time after the click is still considered as the user's click: the click processing of the button is usually adjusted within tens of milliseconds, giving enough margin for slow mobile phones. */
        const val WINDOW_MS = 2_000L
        private const val NONE = Long.MIN_VALUE
    }
}
