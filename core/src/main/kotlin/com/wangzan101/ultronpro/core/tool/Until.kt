package com.wangzan101.ultronpro.core.tool

/**
 * After completing one step in a set of actions, the next step is performed as it must be before the next step; Several items were given to be established simultaneously. The code only makes literal comparisons and does not understand the meaning:
 * [appears] The name of an element on the screen contains this character; [gone] There are no more elements on the screen containing this text; [place] The frontend App package name (mobile) or page address, site (webpage) includes this text;
 * [stable] The interface stops and no longer changes. At most, wait [timeoutMs].
 */
data class Until(
    val appears: String? = null,
    val gone: String? = null,
    val place: String? = null,
    val stable: Boolean = false,
    val timeoutMs: Long = DEFAULT_MS,
) {
    companion object {
        const val DEFAULT_MS = 8_000L
        const val MAX_MS = 20_000L
    }
}

/**
 * and other endings: [met] conditions fulfilled; If not established, [stopped] indicates why no longer waiting—[TIMEOUT] when the deadline is reached, or an unexpected event anticipated in advance:
 * [POPUP] The same app has an extra window (pop-up) or a page pop-up, [SYSTEM_DIALOG] another package's window is closed (permissions, system dialog),
 * [APP_SWITCHED] The front end switched to another app, and [NEW_MESSAGE] the user interrupted. [waitedMs] How long have you been waiting?
 */
data class UntilOutcome(val met: Boolean, val stopped: String?, val waitedMs: Long) {
    companion object {
        const val TIMEOUT = "timeout"
        const val POPUP = "popup"
        const val SYSTEM_DIALOG = "system_dialog"
        const val APP_SWITCHED = "app_switched"
        const val NEW_MESSAGE = "new_message"
    }
}
