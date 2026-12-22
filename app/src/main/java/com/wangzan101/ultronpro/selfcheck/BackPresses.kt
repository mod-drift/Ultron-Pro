package com.wangzan101.ultronpro.selfcheck

/**
 * Press return during the self-check and wait for the page to exit: when you press the input method before, Android will take it away and close the input method (or clear the words that are not on the screen first), and it will not be counted once;
 * If you press [tries] when the input method is not playing, it will be considered a failure if the next page is still there. You can press [maxPresses] at most in total, and the input method cannot be closed and it will not keep pressing.
 */
internal object BackPresses {
    suspend fun until(
        tries: Int,
        maxPresses: Int,
        keyboardUp: suspend () -> Boolean,
        press: suspend () -> Unit,
        left: suspend () -> Boolean,
    ): Boolean {
        var counted = 0
        var presses = 0
        while (counted < tries && presses < maxPresses) {
            val keyboard = keyboardUp()
            press()
            presses++
            if (left()) return true
            if (!keyboard) counted++
        }
        return false
    }
}
