package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.prompt.Feedback

/**
 * When a key in an action is rejected by the system for insufficient injection permission (see [com.wangzan101.ultronpro.core.device.shell.KeyInjection]), the result of rewriting it to the model:
 * If it fails, replace it with the error code [REASON], clearly stating that the system rejected it and retries were useless; Successfully (I did it by another route) Here's a reminder.
 * [fix] is a modification for users (switch named by the vendor, localized text), attached as-is, and the model is passed on to the user.
 */
object KeyInjectDenied {
    const val REASON = "key_inject_denied"

    fun annotate(r: ActionResult, fix: String?): ActionResult = when (r) {
        is ActionResult.Failed ->
            if (r.reason == "ref_expired") r
            else ActionResult.Failed(REASON, listOfNotNull(fix, r.hint).joinToString(" ").ifEmpty { null })
        is ActionResult.Ok -> r.copy(hint = listOfNotNull(r.hint, Feedback["key_inject_denied"], fix).joinToString(" "))
    }
}
