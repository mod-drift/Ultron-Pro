package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.prompt.Feedback

/**
 * When there are keys in the action that are rejected by the system due to lack of injection permission (see [com.wangzan101.ultronpro.core.device.shell.KeyInjection]), the result is rewritten to the model:
 * If it fails, replace it with an error code [REASON], indicating that it is rejected by the system and retrying is useless; if it succeeds (it is done in another way), please attach a reminder.
 * [fix] is a modification for users (name the switch according to the manufacturer, localized text), it is attached as it is, and the model is passed on to users.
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
