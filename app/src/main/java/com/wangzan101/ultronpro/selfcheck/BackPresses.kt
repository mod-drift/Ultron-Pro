package com.wangzan101.ultronpro.selfcheck

/**
 * In self-check, press Back or Wait to leave the page: Press the input method button that was previously displayed; Android will first remove the input method (or clear any unreleased characters), counting as one;
 * If the input method doesn't pop up, press [tries] and the page is still there, so it fails. You can press [maxPresses] at most; if the input method can't close, it won't keep pressing it all the time.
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
