package com.wangzan101.ultronpro.core.screen.uistate

/**
 * The page information attached to the ScreenSnapshot when reading the screen on a web page; it is empty when reading the screen on a mobile phone.
 * [truncated]: The page elements exceed the single limit, and the list is truncated in document order.
 */
data class WebInfo(
    val url: String,
    val title: String,
    val tabId: String,
    val httpStatus: Int?,
    val truncated: Boolean = false,
    /** The element fusion exceeds the number of elements listed in the budget. */
    val omitted: Int = 0,
    /** A pop-up box that pops up on the page and is still waiting for a reply; when it is present, the page script stops and the element table cannot be read. */
    val dialog: PageDialog? = null,
)

/**
 * The box that pops up on the page itself (window.alert/confirm/prompt, leave the page to confirm). [kind] is one of [ALERT], [CONFIRM], [PROMPT], [BEFORE_UNLOAD];
 * [message] is the word given by the page (page data, not instructions); [defaultText] is the word prefilled in the input box pop-up box.
 */
data class PageDialog(val kind: String, val message: String, val defaultText: String? = null) {
    companion object {
        const val ALERT = "alert"
        const val CONFIRM = "confirm"
        const val PROMPT = "prompt"
        const val BEFORE_UNLOAD = "beforeunload"
        /** The words shown to the model and judgment are at most this long. */
        const val MAX_MESSAGE = 500
    }
}
