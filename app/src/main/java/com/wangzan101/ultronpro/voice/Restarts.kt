package com.wangzan101.ultronpro.voice

/**
 * When the recognition service ends for a period of time but no words are heard (no matching, no opening, empty result) during the press and hold period, should you restart it and how long should it take?
 * A normal empty segment (the user pauses for a few seconds) will be reopened immediately; some services will be empty again as soon as they are restarted, and will be empty again soon after they are restarted.
 * If there are too many times, stop reopening and press the end you have heard, so as not to keep the main thread spinning in open, wrong, and open. Pure logic, the time is given by the caller.
 */
class Restarts {
    sealed interface Decision {
        data class Restart(val delayMs: Long) : Decision
        data object GiveUp : Decision
    }

    private var quick = 0
    private var last = Long.MIN_VALUE

    /** Another empty section, [now] is the moment (milliseconds, monotonic clock). */
    fun onEmpty(now: Long): Decision {
        quick = if (last != Long.MIN_VALUE && now - last <= WINDOW_MS) quick + 1 else 1
        last = now
        return when {
            quick > MAX_QUICK -> Decision.GiveUp
            quick > QUICK -> Decision.Restart(BACKOFF_MS)
            else -> Decision.Restart(0)
        }
    }

    /** Word heard: Recount. */
    fun onSpeech() {
        quick = 0
        last = Long.MIN_VALUE
    }

    companion object {
        /** The last time I saw a space, I was "quick and empty." */
        const val WINDOW_MS = 2_000L
        /** After returning to empty space quickly for so many times in a row, it starts to open again after a while. */
        const val QUICK = 3
        /** It will not be reopened if it returns to short position more than this many times in a row. */
        const val MAX_QUICK = 8
        const val BACKOFF_MS = 250L
    }
}
