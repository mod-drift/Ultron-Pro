package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Page information attached to the ScreenSnapshot during webpage screen reading; The phone is empty when reading the screen.
 * [truncated]: Page elements exceed the single entry limit, and the list is truncated in document order.
 */
data class WebInfo(
    val url: String,
    val title: String,
    val tabId: String,
    val httpStatus: Int?,
    val truncated: Boolean = false,
    /** Element fusion exceeds the number of elements not listed in the budget. */
    val omitted: Int = 0,
    /** Pop-up boxes on the page while waiting for a reply; When it is present, the page script stops and the element table cannot be read. */
    val dialog: PageDialog? = null,
)

/**
 * The page itself pops up (window.alert/confirm/prompt, confirm when leaving the page). [kind] is one of [ALERT], [CONFIRM], [PROMPT], [[BEFORE_UNLOAD]];
 * [message] is the word given by the page (page data, not a command); [defaultText] is the word pre-filled in the input box pop-up.
 */
data class PageDialog(val kind: String, val message: String, val defaultText: String? = null) {
    companion object {
        const val ALERT = "alert"
        const val CONFIRM = "confirm"
        const val PROMPT = "prompt"
        const val BEFORE_UNLOAD = "beforeunload"
        /** The most text you can read for the model and the judgment is this long. */
        const val MAX_MESSAGE = 500
    }
}
